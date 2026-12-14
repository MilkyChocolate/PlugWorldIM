package io.github.milkychocolate.plugworldim;

import com.fasterxml.jackson.databind.*;
import io.github.milkychocolate.plugworldim.core.im.GroupsHttp;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.*;
import static org.assertj.core.api.Assertions.*;

class GroupMembersHttpTest {
    @TempDir static Path directory;
    static GroupMembersDatabase db;
    static ConfigurableApplicationContext context;
    static HttpClient client;
    static String base;
    static final ObjectMapper JSON=new ObjectMapper();
    static final UUID A=GroupMembersPostgresTest.A,B=GroupMembersPostgresTest.B,C=GroupMembersPostgresTest.C,D=GroupMembersPostgresTest.D;
    String a,b,c;UUID group;
    @Configuration(proxyBeanMethods=false)
    @EnableAutoConfiguration(exclude={DataSourceAutoConfiguration.class,MybatisAutoConfiguration.class})
    @Import(GroupsHttp.class)
    static class Assembly {}
    @BeforeAll static void start()throws Exception {
        db=new GroupMembersDatabase(directory);
        try{var app=new SpringApplication(Assembly.class);app.addInitializers(c->c.getBeanFactory().registerSingleton("groups",db.groups));
            app.setDefaultProperties(Map.of("server.port",0,"server.address","127.0.0.1","spring.main.banner-mode","off","server.error.include-message","never","server.error.include-stacktrace","never"));
            context=app.run();base="http://127.0.0.1:"+((ServletWebServerApplicationContext)context).getWebServer().getPort();client=HttpClient.newHttpClient();
        }catch(Exception|Error failure){if(context!=null)context.close();db.close();throw failure;}
    }
    @AfterAll static void stop()throws Exception {try{if(client!=null){client.close();assertThat(client.isTerminated()).isTrue();}}finally{try{if(context!=null)context.close();}finally{if(db!=null)db.close();}}}
    @BeforeEach void seed()throws Exception {db.clear();a=db.seed(A,"alice");b=db.seed(B,"bob");c=db.seed(C,"charlie");db.friend(a,B);db.friend(a,C);group=db.groups.create(a,UUID.randomUUID(),List.of(B)).conversationId();db.admin.execute("DELETE FROM user_sync_events");}
    @AfterEach void clean(){db.removeFault();}
    String addPath(){return "/v1/groups/"+group+"/members";}
    static String body(UUID key,UUID... ids)throws Exception{return JSON.writeValueAsString(Map.of("requestId",key,"memberUserIds",List.of(ids)));}
    HttpResponse<String> send(String token,String path,String body,String type)throws Exception {
        var builder=HttpRequest.newBuilder(URI.create(base+path)).timeout(Duration.ofSeconds(30));
        if(body!=null)builder.POST(HttpRequest.BodyPublishers.ofString(body));else builder.GET();
        if(token!=null)builder.header("Authorization","Bearer "+token);if(type!=null)builder.header("Content-Type",type);
        var r=client.send(builder.build(),HttpResponse.BodyHandlers.ofString());assertThat(r.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(r.body()).doesNotContain(a,b,c,"password_hash","PSQLException","org.postgresql");return r;
    }
    JsonNode json(HttpResponse<String> response)throws Exception{return JSON.readTree(response.body());}
    @Test void addOriginalReplayNoopAndVisibleSnapshotMatchContract()throws Exception {
        UUID key=UUID.randomUUID();var first=send(a,addPath(),body(key,C),"application/json");assertThat(first.statusCode()).isEqualTo(200);
        var result=json(first);assertThat(result.path("addedMemberUserIds").get(0).asText()).isEqualTo(C.toString());
        assertThat(json(send(a,addPath(),body(key,C),"application/json"))).isEqualTo(result);
        var noop=json(send(a,addPath(),body(UUID.randomUUID(),C),"application/json"));assertThat(noop.path("addedMemberUserIds")).isEmpty();
        var page=json(send(c,"/v1/conversations?requestId="+key+"&limit=100",null,null));
        var contract=JSON.readTree(Files.readString(db.root.resolve("contracts/http/groups.openapi.json"))).path("components").path("schemas");
        assertFields(result,contract.path("AddResult"));assertFields(page,contract.path("ConversationPage"));
        List<JsonNode> groupRows=new ArrayList<>();page.path("items").forEach(row->{if(row.path("conversationId").asText().equals(group.toString()))groupRows.add(row);});
        assertThat(groupRows).hasSize(3);for(var row:groupRows){assertFields(row,contract.path("MemberView"));assertThat(row.path("member").path("user").size()).isEqualTo(3);}
    }
    static void assertFields(JsonNode actual,JsonNode schema){var fields=new HashSet<String>();actual.fieldNames().forEachRemaining(fields::add);var required=new HashSet<String>();schema.path("required").forEach(n->required.add(n.asText()));assertThat(fields).isEqualTo(required);}
    @Test void currentMemberAndFriendshipRecheckedOnReplay()throws Exception {
        UUID key=UUID.randomUUID();assertThat(send(c,addPath(),body(key,B),"application/json").statusCode()).isEqualTo(403);
        assertThat(send(a,addPath(),body(key,C),"application/json").statusCode()).isEqualTo(200);
        assertThat(send(a,addPath(),body(key,B),"application/json").statusCode()).isEqualTo(409);
        db.admin.update("DELETE FROM friendships WHERE user_high_id=? OR user_low_id=?",C,C);
        assertThat(send(a,addPath(),body(key,C),"application/json").statusCode()).isEqualTo(403);
        db.admin.update("UPDATE sessions SET status='REVOKED' WHERE user_id=?",A);
        assertThat(send(a,addPath(),body(key,C),"application/json").statusCode()).isEqualTo(401);
    }
    @ParameterizedTest @ValueSource(strings={"unknown=x","limit=0","limit=101","limit=01","limit=1&limit=2","afterConversationId=10000000-0000-0000-0000-000000000001","afterMemberUserId=10000000-0000-0000-0000-000000000001","afterConversationId=&afterMemberUserId="})
    void invalidGetQuery(String extra)throws Exception {var r=send(a,"/v1/conversations?requestId="+UUID.randomUUID()+"&"+extra,null,null);assertThat(r.statusCode()).isEqualTo(400);}
    @Test void duplicateRequestGetBodyAndInvisibleBoundary()throws Exception {
        UUID key=UUID.randomUUID();assertThat(send(a,"/v1/conversations?requestId="+key+"&requestId="+key,null,null).statusCode()).isEqualTo(400);
        var request=HttpRequest.newBuilder(URI.create(base+"/v1/conversations?requestId="+key)).header("Authorization","Bearer "+a).method("GET",HttpRequest.BodyPublishers.ofString("{}")).build();
        assertThat(client.send(request,HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(400);
        assertThat(send(c,"/v1/conversations?requestId="+key+"&afterConversationId="+group+"&afterMemberUserId="+B,null,null).statusCode()).isEqualTo(400);
    }
    @Test void tuplePagesCompleteAndRemovedBoundaryRestart()throws Exception {
        UUID key=UUID.randomUUID();String path="/v1/conversations?requestId="+key+"&limit=1";var seen=new HashSet<String>();JsonNode first=null;
        for(int count=0;count<20;count++) {var r=send(a,path,null,null);assertThat(r.statusCode()).isEqualTo(200);var page=json(r);if(first==null)first=page;
            for(var row:page.path("items"))assertThat(seen.add(row.path("conversationId").asText()+row.path("member").path("user").path("userId").asText())).isTrue();
            if(!page.path("hasMore").asBoolean()){assertThat(page.path("next").path("afterConversationId").asText()).isEmpty();break;}
            path="/v1/conversations?requestId="+key+"&limit=1&afterConversationId="+page.path("next").path("afterConversationId").asText()+"&afterMemberUserId="+page.path("next").path("afterMemberUserId").asText();
        }
        assertThat(seen).hasSize(6);
        String conv=first.path("next").path("afterConversationId").asText(),member=first.path("next").path("afterMemberUserId").asText();
        db.admin.update("UPDATE conversation_members SET left_at=now() WHERE conversation_id=?::uuid AND user_id=?::uuid",conv,member);
        assertThat(send(a,"/v1/conversations?requestId="+key+"&afterConversationId="+conv+"&afterMemberUserId="+member,null,null).statusCode()).isEqualTo(400);
        assertThat(send(a,"/v1/conversations?requestId="+key,null,null).statusCode()).isEqualTo(200);
    }
    @ParameterizedTest @ValueSource(strings={"text/plain","application/*","*/*","application/problem+json"})
    void addStrictContentType(String type)throws Exception {assertThat(send(a,addPath(),body(UUID.randomUUID(),C),type).statusCode()).isEqualTo(400);}
    @ParameterizedTest @ValueSource(strings={"{}","[]","null","{\"requestId\":null,\"memberUserIds\":[]}","{\"requestId\":\"10000000-0000-0000-0000-000000000001\",\"memberUserIds\":[],\"extra\":true}"})
    void addMalformedBody(String content)throws Exception {assertThat(send(a,addPath(),content,"application/json").statusCode()).isEqualTo(400);}
    @ParameterizedTest @ValueSource(strings={"conversation","member","receipt","membership-event","commit"})
    void httpNeverReturnsSuccessForRolledBackWrite(String stage)throws Exception {
        UUID key=UUID.randomUUID();db.fail(stage);var r=send(a,addPath(),body(key,C),"application/json");assertThat(r.statusCode()).isEqualTo(500);assertThat(json(r).path("requestId").asText()).isEqualTo(key.toString());
        assertThat(db.mapper.activeMemberIds(group)).containsExactly(A,B);assertThat(db.count("user_sync_events")).isZero();db.removeFault();assertThat(send(a,addPath(),body(key,C),"application/json").statusCode()).isEqualTo(200);
    }
}
