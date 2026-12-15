package io.github.milkychocolate.plugworldim.core.im;

import io.github.milkychocolate.plugworldim.core.persistence.SyncRows;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class SyncPagesTest {
    final UUID user = UUID.randomUUID(), subject = UUID.randomUUID(), member = UUID.randomUUID();
    final SyncCursor cursors = new SyncCursor(new byte[]{1,2,3});
    SyncRows.Event event(long position, String memberId, boolean access) {
        return new SyncRows.Event(position,"membership.changed","membership.changed",UUID.randomUUID().toString(),
                subject.toString(),"9223372036854775807",memberId,true,access);
    }
    SyncRows.Message message(long seq) {
        return new SyncRows.Message(subject,seq,UUID.randomUUID(),user,UUID.randomUUID(),Instant.EPOCH,"TEXT","hello");
    }
    @Test void signedCursorAndMemberAreExact() {
        var page = SyncPages.user(user,cursors,new SyncRequest.User(UUID.randomUUID(),"0",1),0,
                List.of(event(4,member.toString(),true),event(8,member.toString(),true)));
        assertThat(page.hasMore()).isTrue();
        assertThat(cursors.decode(user,page.nextCursor())).isEqualTo(4L);
        assertThat(page.events().getFirst()).containsEntry("userId",member).containsEntry("revision",Long.MAX_VALUE);
    }
    @Test void invalidLookaheadAndAccessLossFailClosed() {
        var request = new SyncRequest.User(UUID.randomUUID(),"0",1);
        var good = event(1,member.toString(),true);
        for(var bad : List.of(event(2,null,true),event(2,"bad",true),event(2,member.toString(),false),good))
            assertThatThrownBy(()->SyncPages.user(user,cursors,request,0,List.of(good,bad)))
                    .isInstanceOf(IllegalStateException.class);
    }
    @Test void unavailableAccessIsNotAStorageFailureOrAPublicTombstone() {
        var request = new SyncRequest.User(UUID.randomUUID(),"0",1);
        var denied = event(1,member.toString(),false);
        assertThatThrownBy(()->SyncPages.user(user,cursors,request,0,List.of(denied)))
                .isExactlyInstanceOf(SyncPages.AccessUnavailable.class);
        var missing = new SyncRows.Event(1,denied.kind(),denied.payloadKind(),denied.eventId(),
                denied.subjectId(),denied.revision(),denied.memberId(),false,false);
        assertThatThrownBy(()->SyncPages.user(user,cursors,request,0,List.of(missing)))
                .isExactlyInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->SyncPages.user(user,cursors,request,0,List.of(event(1,"bad",false))))
                .isExactlyInstanceOf(IllegalStateException.class);
    }
    @Test void historyChecksHeadAndOriginalRequestId() {
        var request = new SyncRequest.Conversation(UUID.randomUUID(),subject,0,1);
        var first = message(1); var second = message(2);
        var page = SyncPages.conversation(request,3,List.of(first,second));
        assertThat(page.hasMore()).isTrue();
        assertThat(page.messages().getFirst()).containsEntry("requestId",first.requestId());
        assertThatThrownBy(()->SyncPages.conversation(request,3,List.of(first))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->SyncPages.conversation(request,3,List.of(first,message(3)))).isInstanceOf(IllegalStateException.class);
        var max = new SyncRequest.Conversation(UUID.randomUUID(),subject,Long.MAX_VALUE,100);
        assertThat(SyncPages.conversation(max,3,List.of()).messages()).isEmpty();
    }
}
