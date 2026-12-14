package io.github.milkychocolate.plugworldim;

import com.fasterxml.jackson.databind.*;
import io.github.milkychocolate.plugworldim.core.im.GroupsHttp;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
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

/** Real HTTP, formal PG16 schema and production creation XML; explicit adapter assembly. */
class GroupCreateHttpTest {
    @TempDir static Path directory;
    static GroupCreateDatabase db;
    static ConfigurableApplicationContext context;
    static HttpClient client;
    static String base,a,b,c;
    static final ObjectMapper JSON=new ObjectMapper();
    static final UUID A=GroupCreatePostgresTest.A,B=GroupCreatePostgresTest.B,C=GroupCreatePostgresTest.C;
    static JsonNode contract;
    @Configuration(proxyBeanMethods=false)
    @EnableAutoConfiguration(exclude={DataSourceAutoConfiguration.class,MybatisAutoConfiguration.class})
    @Import(GroupsHttp.class)
    static class Assembly { }
    @BeforeAll static void start()throws Exception {
        db=new GroupCreateDatabase(directory);
        try {
            contract=JSON.readTree(Files.readString(db.root.resolve("contracts/http/groups.openapi.json")));
            var app=new SpringApplication(Assembly.class);
            app.addInitializers(c->c.getBeanFactory().registerSingleton("groups",db.groups));
            app.setDefaultProperties(Map.of("server.port",0,"server.address","127.0.0.1","spring.main.banner-mode","off",
                    "server.error.include-message","never","server.error.include-stacktrace","never","server.error.include-binding-errors","never"));
            context=app.run();base="http://127.0.0.1:"+((ServletWebServerApplicationContext)context).getWebServer().getPort();
            client=HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        } catch(Exception | Error failure) {if(context!=null)context.close();db.close();throw failure;}
    }
    @AfterAll static void stop()throws Exception {
        try {if(client!=null){client.close();assertThat(client.isTerminated()).isTrue();}}
        finally {try {if(context!=null){context.close();assertThat(context.isActive()).isFalse();}}finally {if(db!=null)db.close();}}
    }
    @BeforeEach void clean()throws Exception {db.clear();a=db.seed(A,"alice");b=db.seed(B,"bob");c=db.seed(C,"charlie");db.friend(a,B);db.friend(a,C);}
    @AfterEach void cleanupFault(){db.removeFault();}
    static String body(UUID request,UUID... members)throws Exception {return JSON.writeValueAsString(Map.of("requestId",request,"memberUserIds",List.of(members)));}
    static HttpRequest.Builder request(String path,String content,String type) {
        var builder=HttpRequest.newBuilder(URI.create(base+path)).timeout(Duration.ofSeconds(30)).header("Accept","application/json")
                .POST(content==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(content));
        if(type!=null)builder.header("Content-Type",type);return builder;
    }
    static HttpResponse<String> send(String token,String content)throws Exception {return send(token,content,"/v1/groups","application/json");}
    static HttpResponse<String> send(String token,String content,String path,String type)throws Exception {
        var builder=request(path,content,type);if(token!=null)builder.header("Authorization","Bearer "+token);
        return client.send(builder.build(),HttpResponse.BodyHandlers.ofString());
    }
    static JsonNode result(HttpResponse<String> response,int status)throws Exception {
        assertThat(response.statusCode()).isEqualTo(status);assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(response.body()).doesNotContain(a,b,c,"password_hash","PSQLException","org.postgresql","INSERT INTO","SELECT ","stackTrace","pwim_group_create_core","injected isolated group failure");
        return JSON.readTree(response.body());
    }
    static void error(HttpResponse<String> response,int status,String code)throws Exception {
        var value=result(response,status);assertThat(value.path("error").path("code").asText()).isEqualTo(code);
        assertThat(UUID.fromString(value.path("requestId").asText()).toString()).isEqualToIgnoringCase(value.path("requestId").asText());
    }
    @Test void contractRetainsCreationRouteAndValidationWhenOtherGroupRoutesAreAdded() {
        assertThat(contract.path("openapi").asText()).isEqualTo("3.1.0");
        var creationMethods=new HashSet<String>();
        contract.path("paths").path("/v1/groups").fieldNames().forEachRemaining(creationMethods::add);
        assertThat(creationMethods).containsExactly("post");
        assertThat(contract.path("paths").path("/v1/groups").path("post").path("responses").has("201")).isTrue();
        assertThat(contract.at("/components/schemas/CreateRequest/properties/memberUserIds/maxItems").asInt()).isEqualTo(100);
        assertThat(contract.at("/components/schemas/CreateRequest/additionalProperties").asBoolean()).isFalse();
    }
    @Test void committedCreateAndLostResponseReplayReturnIdenticalOriginal201Body()throws Exception {
        UUID id=UUID.randomUUID();String content=body(id,B);
        var first=result(send(a,content),201);var replay=result(send(a,body(id,B,B)),201);
        assertThat(first).isEqualTo(replay);
        var properties=contract.at("/components/schemas/CreateResult/properties");
        Set<String> expected=new HashSet<>();properties.fieldNames().forEachRemaining(expected::add);
        assertThat(first.fieldNames()).toIterable().containsExactlyInAnyOrderElementsOf(expected);
        assertThat(contract.at("/components/schemas/CreateResult/required")).extracting(JsonNode::asText).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(first.path("requestId").asText()).isEqualTo(id.toString());
        assertThat(first.path("addedMemberUserIds").get(0).asText()).isEqualTo(A.toString());
        assertThat(first.path("addedMemberUserIds").get(1).asText()).isEqualTo(B.toString());
        assertThat(java.time.Instant.parse(first.path("createdAt").asText())).isNotNull();
        UUID group=UUID.fromString(first.path("conversationId").asText());
        assertThat(db.admin.queryForObject("SELECT count(*) FROM conversation_members WHERE conversation_id=? AND user_id=?",Integer.class,group,C)).isZero();
        System.out.println("GROUP_CREATE_FIXTURE requestId="+first.path("requestId").asText()+" conversationId="+group+
                " initialMembers="+first.path("addedMemberUserIds")+" excludedUserId="+C+" excludedMemberRows=0");
        assertThat(db.groupCount()).isEqualTo(1);assertThat(db.count("user_sync_events")).isEqualTo(6);
    }
    @Test void uppercaseUuidInputsProduceCanonicalResultAndSameReplay()throws Exception {
        UUID id=UUID.fromString("abcdefab-cdef-abcd-efab-cdefabcdefab");
        var first=result(send(a,body(id,B).toUpperCase(Locale.ROOT).replace("REQUESTID","requestId").replace("MEMBERUSERIDS","memberUserIds")),201);
        assertThat(first.path("requestId").asText()).isEqualTo(id.toString());assertThat(result(send(a,body(id,B)),201)).isEqualTo(first);
    }
    @Test void sortedDistinctTargetsHaveCanonicalThreeMemberResultAndSpecificEvents()throws Exception {
        var value=result(send(a,body(UUID.randomUUID(),B,C,B)),201);
        assertThat(value.path("addedMemberUserIds")).hasSize(3);
        assertThat(value.path("addedMemberUserIds").get(0).asText()).isEqualTo(C.toString());
        assertThat(value.path("addedMemberUserIds").get(1).asText()).isEqualTo(A.toString());
        assertThat(value.path("addedMemberUserIds").get(2).asText()).isEqualTo(B.toString());assertThat(db.count("user_sync_events")).isEqualTo(12);
    }
    @Test void conflictAndAuthorizationErrorsRemainExplicitAndCorrelated()throws Exception {
        UUID id=UUID.randomUUID();result(send(a,body(id,B)),201);
        var conflict=send(a,body(id,C));error(conflict,409,"GROUP_REQUEST_CONFLICT");
        assertThat(JSON.readTree(conflict.body()).path("requestId").asText()).isEqualTo(id.toString());
        error(send(b,body(UUID.randomUUID(),C)),403,"AUTHORIZATION_DENIED");assertThat(db.groupCount()).isEqualTo(1);
    }
    @Test void revokedCurrentSessionCannotReplaySuccessfulRequest()throws Exception {
        UUID id=UUID.randomUUID();result(send(a,body(id,B)),201);db.admin.update("UPDATE sessions SET status='REVOKED' WHERE user_id=?",A);
        error(send(a,body(id,B)),401,"AUTH_SESSION_REVOKED");assertThat(db.groupCount()).isEqualTo(1);assertThat(db.count("user_sync_events")).isEqualTo(6);
    }
    @ParameterizedTest @ValueSource(strings={"missing","duplicate","wrong-scheme","empty","comma","whitespace","invalid-token"})
    void malformedAuthenticationNeverWrites(String variant)throws Exception {
        var builder=request("/v1/groups",body(UUID.randomUUID(),B),"application/json");
        switch(variant) {
            case "duplicate"->builder.header("Authorization","Bearer "+a).header("Authorization","Bearer "+a);
            case "wrong-scheme"->builder.header("Authorization","Basic invalid");
            case "empty"->builder.header("Authorization","Bearer ");
            case "comma"->builder.header("Authorization","Bearer "+a+",invalid");
            case "whitespace"->builder.header("Authorization","Bearer invalid invalid");
            case "invalid-token"->builder.header("Authorization","Bearer invalid");
        }
        error(client.send(builder.build(),HttpResponse.BodyHandlers.ofString()),401,variant.equals("invalid-token")?"AUTH_TOKEN_INVALID":"AUTH_REQUIRED");db.noGroupWrites();
    }
    @ParameterizedTest @ValueSource(strings={"empty","null","array","truncated","trailing","duplicate-key","unknown-field","missing-field","wrong-request-type","short-uuid","empty-members","wrong-members-type","null-member","self","too-many","too-large","query"})
    void malformedBodiesAreRejectedAtomically(String variant)throws Exception {
        String content=body(UUID.randomUUID(),B),path="/v1/groups";
        content=switch(variant) {
            case "empty"->"";case "null"->"null";case "array"->"[]";case "truncated"->"{";
            case "trailing"->content+" {}";
            case "duplicate-key"->content.replaceFirst("\\{","{\"requestId\":\""+UUID.randomUUID()+"\",");
            case "unknown-field"->content.substring(0,content.length()-1)+",\"actorId\":\""+A+"\"}";
            case "missing-field"->"{\"requestId\":\""+UUID.randomUUID()+"\"}";
            case "wrong-request-type"->"{\"requestId\":1,\"memberUserIds\":[\""+B+"\"]}";
            case "short-uuid"->"{\"requestId\":\"1-1-1-1-1\",\"memberUserIds\":[\""+B+"\"]}";
            case "empty-members"->body(UUID.randomUUID());
            case "wrong-members-type"->"{\"requestId\":\""+UUID.randomUUID()+"\",\"memberUserIds\":\""+B+"\"}";
            case "null-member"->"{\"requestId\":\""+UUID.randomUUID()+"\",\"memberUserIds\":[null]}";
            case "self"->body(UUID.randomUUID(),A);
            case "too-many"->JSON.writeValueAsString(Map.of("requestId",UUID.randomUUID(),"memberUserIds",Collections.nCopies(101,B)));
            case "too-large"->" ".repeat(16384)+content;
            default->content;
        };
        if(variant.equals("query"))path+="?actorId="+A;
        error(send(a,content,path,"application/json"),400,"VALIDATION_FAILED");db.noGroupWrites();
    }
    @ParameterizedTest @ValueSource(strings={"missing","text/plain","*/*","application/*","application/problem+json","application/json,application/json"})
    void onlyConcreteJsonMediaTypeIsAccepted(String type)throws Exception {
        error(send(a,body(UUID.randomUUID(),B),"/v1/groups",type.equals("missing")?null:type),400,"VALIDATION_FAILED");db.noGroupWrites();
    }
    @Test void jsonMediaTypeAllowsCaseAndParameters()throws Exception {result(send(a,body(UUID.randomUUID(),B),"/v1/groups","Application/JSON; charset=UTF-8"),201);}
    @ParameterizedTest @ValueSource(strings={"member","receipt","membership-event","commit"})
    void failedInsertOrDeferredCommitCannotReturnHttpSuccessOrLeakSql(String fault)throws Exception {
        UUID id=UUID.randomUUID();db.fail(fault);error(send(a,body(id,B)),500,"INTERNAL_SERVER_ERROR");db.noGroupWrites();
        db.removeFault();result(send(a,body(id,B)),201);assertThat(db.groupCount()).isEqualTo(1);assertThat(db.count("user_sync_events")).isEqualTo(6);
    }
    @Test void concurrentHttpRetriesHaveIdenticalCommittedReceipts()throws Exception {
        UUID id=UUID.randomUUID();String content=body(id,B);var results=new ArrayList<JsonNode>();
        try(var pool=Executors.newFixedThreadPool(4)) {
            var start=new CountDownLatch(1);var futures=new ArrayList<Future<HttpResponse<String>>>();
            for(int i=0;i<4;i++)futures.add(pool.submit(()->{start.await();return send(a,content);}));
            start.countDown();for(var future:futures)results.add(result(future.get(30,TimeUnit.SECONDS),201));
        }
        assertThat(results).containsOnly(results.getFirst());assertThat(db.groupCount()).isEqualTo(1);assertThat(db.count("group_operation_receipts")).isEqualTo(1);assertThat(db.count("user_sync_events")).isEqualTo(6);
    }
}
