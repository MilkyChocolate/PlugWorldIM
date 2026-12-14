package io.github.milkychocolate.plugworldim.core.im;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.milkychocolate.plugworldim.auth.ApiFailure;
import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.core.persistence.GroupMapper;
import java.time.Instant;
import java.util.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Group operation transaction core. Registration and Gateway routing are separate integrations. */
public final class Groups {
    private static final Comparator<UUID> ORDER = Comparator.comparing(UUID::toString);
    private static final ObjectMapper JSON = new ObjectMapper();
    private final GroupMapper groups;
    private final AuthService auth;
    private final TransactionTemplate transaction;

    public Groups(GroupMapper groups, AuthService auth, TransactionTemplate transaction) {
        this.groups=Objects.requireNonNull(groups); this.auth=Objects.requireNonNull(auth);
        this.transaction=Objects.requireNonNull(transaction);
    }

    public CreateResult create(String token, UUID requestId, List<UUID> rawTargets) {
        UUID actor=identity(token);
        if(requestId==null || rawTargets==null || rawTargets.isEmpty() || rawTargets.size()>100) throw invalid();
        var targetSet=new TreeSet<>(ORDER);
        for(UUID user:rawTargets) {
            if(user==null || actor.equals(user)) throw invalid();
            targetSet.add(user);
        }
        List<UUID> targets=List.copyOf(targetSet);
        var allSet=new TreeSet<>(ORDER); allSet.addAll(targets); allSet.add(actor);
        List<UUID> all=List.copyOf(allSet);
        return Objects.requireNonNull(transaction.execute(status->{
            if(!all.equals(groups.lockUsers(all))) throw denied();
            identity(token); // Recheck authoritative session after waiting for sorted user locks.
            for(UUID target:targets) if(!groups.friends(actor,target)) throw denied();
            var receipt=groups.receipt(actor,requestId);
            var existing=groups.creation(actor,requestId);
            if(receipt!=null) {
                validateIdentity(existing,actor,requestId,receipt.conversationId());
                List<UUID> previousTargets=storedIds(receipt.targetsJson());
                List<UUID> previousAdded=storedIds(receipt.addedJson());
                var expectedAdded=new TreeSet<>(ORDER); expectedAdded.addAll(previousTargets); expectedAdded.add(actor);
                if(previousTargets.isEmpty() || previousTargets.contains(actor)
                        || !List.copyOf(expectedAdded).equals(previousAdded) || receipt.createdAt()==null)
                    throw corrupt();
                if(!targets.equals(previousTargets)) throw failure(409,"GROUP_REQUEST_CONFLICT");
                identity(token);
                return new CreateResult(requestId,receipt.conversationId(),previousAdded,receipt.createdAt());
            }
            if(existing!=null) throw corrupt();
            UUID conversation=UUID.randomUUID();
            one(groups.insertGroup(conversation,actor,requestId));
            for(UUID user:all) one(groups.insertMember(conversation,user,user.equals(actor)?"OWNER":"MEMBER"));
            Instant stamp=Objects.requireNonNull(groups.insertReceipt(actor,requestId,conversation,array(targets),array(all)));
            var persisted=groups.creation(actor,requestId);
            validateIdentity(persisted,actor,requestId,conversation);
            var members=groups.members(conversation);
            if(members.size()!=all.size()) throw corrupt();
            for(int i=0;i<all.size();i++) {
                var member=members.get(i);
                if(!all.get(i).equals(member.userId()) || !member.active() || member.revision()<1
                        || !(member.userId().equals(actor)?"OWNER":"MEMBER").equals(member.role())) throw corrupt();
            }
            for(UUID recipient:all) {
                one(groups.insertEvent(recipient,UUID.randomUUID(),"conversation.changed",conversation,persisted.revision(),null));
                for(var member:members)
                    one(groups.insertEvent(recipient,UUID.randomUUID(),"membership.changed",conversation,member.revision(),member.userId()));
            }
            identity(token);
            return new CreateResult(requestId,conversation,all,stamp);
        }));
    }

    public CreateResult add(String token, UUID conversation, UUID requestId, List<UUID> rawTargets) {
        UUID actor=identity(token);
        if(conversation==null || requestId==null || rawTargets==null || rawTargets.isEmpty() || rawTargets.size()>100) throw invalid();
        var targetSet=new TreeSet<>(ORDER);
        for(UUID target:rawTargets) { if(target==null || target.equals(actor)) throw invalid(); targetSet.add(target); }
        List<UUID> targets=List.copyOf(targetSet);
        boolean joined=TransactionSynchronizationManager.isActualTransactionActive();
        for(int attempt=0;attempt<8;attempt++) {
            try {
                return Objects.requireNonNull(transaction.execute(status->{
                    var lockSet=new TreeSet<>(ORDER);
                    lockSet.add(actor);lockSet.addAll(targets);lockSet.addAll(groups.activeMemberIds(conversation));
                    List<UUID> locked=List.copyOf(lockSet);
                    if(!locked.equals(groups.lockUsers(locked))) throw denied();
                    identity(token);
                    var row=groups.lockConversation(conversation);
                    if(row==null || !"GROUP".equals(row.kind())) throw denied();
                    List<UUID> current=groups.activeMemberIds(conversation);
                    if(!current.contains(actor)) throw denied();
                    // Release every lock and restart, never acquire a newly discovered user after the conversation.
                    if(!lockSet.containsAll(current)) throw new ExpandedMembership();
                    var before=groups.members(conversation);
                    for(UUID target:targets) if(!groups.friends(actor,target)) throw denied();
                    var receipt=groups.addReceipt(actor,requestId,conversation);
                    if(receipt!=null) {
                        List<UUID> prior=storedIds(receipt.targetsJson()),added=storedIds(receipt.addedJson());
                        if(!conversation.equals(receipt.conversationId()) || receipt.createdAt()==null || prior.isEmpty()
                                || prior.contains(actor) || !prior.containsAll(added)) throw corrupt();
                        if(!prior.equals(targets)) throw failure(409,"GROUP_REQUEST_CONFLICT");
                        identity(token);
                        return new CreateResult(requestId,conversation,added,receipt.createdAt());
                    }
                    var added=new ArrayList<UUID>();
                    for(UUID target:targets) {
                        var old=before.stream().filter(m->m.userId().equals(target)).findFirst().orElse(null);
                        if(old==null || !old.active()) { one(groups.activateMember(conversation,target));added.add(target); }
                    }
                    Instant stamp=Objects.requireNonNull(groups.insertAddReceipt(actor,requestId,conversation,array(targets),array(added)));
                    if(!added.isEmpty()) {
                        long revision=groups.advanceConversation(conversation);
                        var finalMembers=groups.members(conversation).stream().filter(GroupMapper.Member::active).toList();
                        for(var recipient:finalMembers) {
                            if(!lockSet.contains(recipient.userId())) throw corrupt();
                            one(groups.insertEvent(recipient.userId(),UUID.randomUUID(),"conversation.changed",conversation,revision,null));
                            for(var member:finalMembers) if(added.contains(member.userId()))
                                one(groups.insertEvent(recipient.userId(),UUID.randomUUID(),"membership.changed",conversation,member.revision(),member.userId()));
                        }
                    }
                    identity(token);
                    return new CreateResult(requestId,conversation,added,stamp);
                }));
            } catch(ExpandedMembership retry) {
                if(joined) throw new IllegalStateException("Group membership expanded inside caller transaction; retry the entire transaction",retry);
            }
        }
        throw new IllegalStateException("Group membership changed repeatedly; retry the original operation");
    }

    public SnapshotPage snapshot(String token, UUID requestId, int limit, UUID afterConversation, UUID afterMember) {
        UUID actor=identity(token);
        if(requestId==null || limit<1 || limit>100 || (afterConversation==null)!=(afterMember==null)) throw invalid();
        return Objects.requireNonNull(transaction.execute(status->{
            if(!groups.lockUsers(List.of(actor)).equals(List.of(actor))) throw denied();
            identity(token);
            var rows=groups.snapshot(actor,afterConversation,afterMember,limit+1);
            if(rows.isEmpty() || !rows.getFirst().cursorValid()) throw invalid();
            var visible=rows.stream().filter(r->r.conversationId()!=null).toList();
            boolean more=visible.size()>limit;
            var items=List.copyOf(visible.subList(0,Math.min(limit,visible.size())));
            UUID nextConversation=null,nextMember=null;
            if(more) {var last=items.getLast();nextConversation=last.conversationId();nextMember=last.userId();}
            identity(token);
            return new SnapshotPage(requestId,items,more,nextConversation,nextMember);
        }));
    }

    private static final class ExpandedMembership extends RuntimeException { }
    public record SnapshotPage(UUID requestId,List<GroupMapper.SnapshotRow> items,boolean hasMore,
                               UUID afterConversationId,UUID afterMemberUserId) {
        public SnapshotPage { items=List.copyOf(items); }
    }
    private UUID identity(String token) { return UUID.fromString(auth.authenticate(token).userId()); }
    private static void validateIdentity(GroupMapper.Conversation row,UUID actor,UUID request,UUID conversation) {
        if(row==null || !conversation.equals(row.conversationId()) || !"GROUP".equals(row.kind())
                || !actor.equals(row.createdBy()) || !request.equals(row.requestId()) || row.revision()<1) throw corrupt();
    }
    private static List<UUID> storedIds(String json) {
        try {
            JsonNode array=JSON.readTree(json);
            if(array==null || !array.isArray()) throw corrupt();
            var ids=new ArrayList<UUID>();
            for(var node:array) {
                if(!node.isTextual()) throw corrupt();
                UUID id=UUID.fromString(node.textValue());
                if(!id.toString().equals(node.textValue())) throw corrupt();
                if(!ids.isEmpty() && ORDER.compare(ids.getLast(),id)>=0) throw corrupt();
                ids.add(id);
            }
            return List.copyOf(ids);
        } catch(java.io.IOException | IllegalArgumentException malformed) { throw corrupt(); }
    }
    private static String array(List<UUID> users) { return "{"+String.join(",",users.stream().map(UUID::toString).toList())+"}"; }
    private static void one(int count) { if(count!=1) throw corrupt(); }
    private static IllegalStateException corrupt() { return new IllegalStateException("Persisted group creation result is inconsistent"); }
    private static ApiFailure invalid() { return failure(400,"VALIDATION_FAILED"); }
    private static ApiFailure denied() { return failure(403,"AUTHORIZATION_DENIED"); }
    private static ApiFailure failure(int status,String code) { return new ApiFailure(status,code,code); }
    public record CreateResult(UUID requestId,UUID conversationId,List<UUID> addedMemberUserIds,Instant createdAt) {
        public CreateResult { addedMemberUserIds=List.copyOf(addedMemberUserIds); }
    }
}
