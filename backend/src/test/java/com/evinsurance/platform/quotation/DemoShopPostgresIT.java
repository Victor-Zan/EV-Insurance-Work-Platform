package com.evinsurance.platform.quotation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.evinsurance.platform.identity.infrastructure.JwtService;
import com.evinsurance.platform.identity.infrastructure.UserMapper;
import java.nio.file.Files;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.*;

/** Dedicated PostgreSQL/API tests. Arrival metadata are synthetic fixtures, not MinIO/native-upload evidence. */
@SpringBootTest
@AutoConfigureMockMvc(print=org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint.NONE)
@ActiveProfiles("dev")
class DemoShopPostgresIT {
    private static final String SCHEMA="demo_shop_"+UUID.randomUUID().toString().replace("-","");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) throws Exception {
        var url=com.evinsurance.platform.support.PostgresTestEnvironment.url();
        var directory=Files.createTempDirectory("s06-foundation-");directory.toFile().deleteOnExit();var seed=directory.resolve("V2.1__development_foundation.sql");seed.toFile().deleteOnExit();
        try(var input=DemoShopPostgresIT.class.getResourceAsStream("/db/dev/V2.1__development_foundation.sql")){Files.copy(Objects.requireNonNull(input),seed);}
        r.add("spring.flyway.locations",()->"classpath:db/migration,filesystem:"+directory);
        r.add("spring.datasource.url",()->com.evinsurance.platform.support.PostgresTestEnvironment.schemaUrl(SCHEMA));r.add("spring.datasource.username",()->System.getenv("TEST_DB_USERNAME"));r.add("spring.datasource.password",()->System.getenv("TEST_DB_PASSWORD"));
        r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);
        byte[] key=new byte[32];new java.security.SecureRandom().nextBytes(key);r.add("JWT_SECRET_BASE64",()->Base64.getEncoder().encodeToString(key));r.add("JWT_TTL_SECONDS",()->"1800");
        r.add("DEMO_REPAIR_SHOP_USER_ID",()->"90000001");r.add("DEMO_REPAIR_SHOP_USERNAME",()->"workshop_demo_all");
        r.add("OCR_WORKER_ENABLED",()->"false");r.add("WECHAT_LOGIN_ENABLED",()->"false");
        String password=UUID.randomUUID().toString();for(String role:List.of("ADMIN","CUSTOMER_SERVICE","REPAIR_SHOP","OWNER"))r.add("DEV_"+role+"_PASSWORD",()->password);
    }
    @Autowired MockMvc mvc; @Autowired ObjectMapper json; @Autowired JdbcTemplate db; @Autowired UserMapper users; @Autowired JwtService jwt;
    private long user(String name){return users.accessByUsername(name).id();}
    private String token(String name){return jwt.issue(users.accessByUsername(name).current()).accessToken();}
    private JsonNode getAs(String token,String path,int expected) throws Exception {var response=mvc.perform(get("/api/v1/"+path).header("Authorization","Bearer "+token)).andReturn().getResponse();assertThat(response.getStatus()).as("%s: %s",path,response.getContentAsString()).isEqualTo(expected);return json.readTree(response.getContentAsString()).path("data");}
    private JsonNode postAs(String token,String path,Object body,String key,int expected) throws Exception {var response=mvc.perform(post("/api/v1/"+path).header("Authorization","Bearer "+token).header("Idempotency-Key",key).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body))).andReturn().getResponse();assertThat(response.getStatus()).as("%s: %s",path,response.getContentAsString()).isEqualTo(expected);return json.readTree(response.getContentAsString()).path("data");}

    private UUID fixture(long shop) {
        UUID id=UUID.randomUUID();long staff=user("dev_customer_service");
        db.update("INSERT INTO work_order(id,business_no,claim_no,current_responsible_id,owner_phone,vehicle_plate,shop_id,status,version,created_by,updated_by) VALUES(?,?,?,?,'13800000000','DEMO-SYNTHETIC',?,'PENDING_ACCEPTANCE',1,?,?)",id,"DEMO-"+id.toString().substring(0,12),"DEMO-"+id,staff,shop,staff,staff);
        db.update("INSERT INTO work_order_assignment(work_order_id,assignment_version,shop_id,status,assigned_by) VALUES(?,3,?,'PENDING',?)",id,shop,staff);
        db.update("INSERT INTO audit_log(actor_id,actor_roles,action,object_type,object_id,summary,trace_id) VALUES(?,'CUSTOMER_SERVICE','WORK_ORDER_DISPATCH','WORK_ORDER',?,'Synthetic demo dispatch',?)",staff,id.toString(),UUID.randomUUID().toString());
        return id;
    }
    private UUID metadata(UUID id,long shop,String category) {
        UUID file=UUID.randomUUID();
        db.update("INSERT INTO case_file(id,work_order_id,group_id,category,version_no,state,object_key,original_name,content_type,byte_size,sha256,shop_id,assignment_version,uploaded_by) VALUES(?,?,?,?,1,'ACTIVE',?,'synthetic.png','image/png',1,?,?,3,90000001)",file,id,UUID.randomUUID(),category,"demo-not-uploaded/"+file,"0".repeat(64),shop);
        db.update("INSERT INTO audit_log(actor_id,actor_roles,action,object_type,object_id,summary,trace_id) VALUES(90000001,'REPAIR_SHOP','FILE_UPLOAD','CASE_FILE',?,'Synthetic file metadata fixture',?)",file.toString(),UUID.randomUUID().toString());
        return file;
    }
    @Test void crossShopDemoKeepsAssignmentsRolesVersionsAndAttribution() throws Exception {
        long own=users.accessByUsername("dev_repair_shop").shopId(),admin=user("dev_admin");
        long foreign=db.queryForObject("INSERT INTO repair_shop(name,code) VALUES('Synthetic demo foreign shop','DEMO-FOREIGN') RETURNING id",Long.class);
        db.update("INSERT INTO app_user(id,username,display_name,password_hash,activated) VALUES(90000001,'workshop_demo_all','Synthetic demo account','not-a-password',true)");
        users.addRole(90000001,"REPAIR_SHOP");users.addShopAccount(90000001,own,admin);
        String demo=token("workshop_demo_all"),normal=token("dev_repair_shop");
        var first=fixture(own);var second=fixture(foreign);
        assertThat(getAs(demo,"work-orders?size=100",200).path("total").asInt()).isEqualTo(2);
        assertThat(getAs(normal,"work-orders?size=100",200).path("total").asInt()).isEqualTo(1);
        getAs(normal,"work-orders/"+second,403);
        var todos=getAs(demo,"notifications/todos?size=100",200);
        assertThat(todos.path("records").size()).isEqualTo(2);
        var notices=getAs(demo,"notifications?size=100",200);
        assertThat(notices.path("total").asInt()).isEqualTo(2);
        assertThat(getAs(normal,"notifications?size=100",200).path("total").asInt()).isEqualTo(1);
        for(var id:List.of(first,second)){
            long assigned=id.equals(first)?own:foreign;
            getAs(demo,"work-orders/"+id,200);
            postAs(demo,"work-orders/"+id+"/accept",Map.of("assignmentVersion",2),UUID.randomUUID().toString(),409);
            String key=UUID.randomUUID().toString();
            postAs(demo,"work-orders/"+id+"/accept",Map.of("assignmentVersion",3),key,200);
            postAs(demo,"work-orders/"+id+"/accept",Map.of("assignmentVersion",3),key,200);
            postAs(demo,"work-orders/"+id+"/arrive",Map.of("assignmentVersion",3),UUID.randomUUID().toString(),200);
            metadata(id,assigned,"ARRIVAL_PHOTO");
            getAs(demo,"materials/cases/"+id,200);
            getAs(demo,"quotations/cases/"+id+"/ocr/configuration",200);
            getAs(demo,"repairs/cases/"+id,200);
            var quote=postAs(demo,"quotations/cases/"+id+"/raw-quotes",Map.of("expectedVersion",0,"assignmentVersion",3,"lines",List.of(Map.of("description","Synthetic part","quantity",2,"unitPrice","12.50"))),UUID.randomUUID().toString(),200);
            assertThat(quote.path("rawQuote").path("total").asText()).isEqualTo("25.00");
            assertThat(quote.has("formalQuote")).isFalse();
            assertThat(db.queryForObject("SELECT shop_id FROM quote_raw WHERE work_order_id=?",Long.class,id)).isEqualTo(assigned);
            assertThat(db.queryForObject("SELECT shop_id FROM work_order WHERE id=?",Long.class,id)).isEqualTo(assigned);
            postAs(demo,"quotations/cases/"+id+"/start-repair",Map.of("expectedVersion",quote.path("version").asInt(),"assignmentVersion",3),UUID.randomUUID().toString(),409);
            postAs(demo,"quotations/cases/"+id+"/assessments",Map.of("expectedVersion",0,"amount","1.00"),UUID.randomUUID().toString(),403);

            metadata(id,assigned,"SCENE_PHOTO");String staff=token("dev_customer_service"),base="quotations/cases/"+id;
            var context=postAs(staff,base+"/formal-quotes",Map.of("expectedVersion",quote.path("version").asInt(),"rawQuoteId",quote.path("rawQuote").path("id").asText(),"mode","FIXED_AMOUNT","fixedAmount","0.00"),UUID.randomUUID().toString(),200);
            context=postAs(staff,base+"/assessments",Map.of("expectedVersion",context.path("version").asInt(),"amount","25.00"),UUID.randomUUID().toString(),200);
            context=postAs(staff,base+"/confirmations/INSURER",Map.of("expectedVersion",context.path("version").asInt()),UUID.randomUUID().toString(),200);
            context=postAs(staff,base+"/confirmations/CUSTOMER_SERVICE",Map.of("expectedVersion",context.path("version").asInt(),"assessmentId",context.path("assessment").path("id").asText(),"amount","25.00","originalReviewed",true),UUID.randomUUID().toString(),200);
            assertThat(context.path("status").asText()).isEqualTo("REPAIRING");
            UUID progress=metadata(id,assigned,"PROGRESS_PHOTO"),completion=metadata(id,assigned,"COMPLETION_PHOTO");
            postAs(demo,"repairs/cases/"+id+"/progress",Map.of("expectedVersion",0,"assignmentVersion",3,"note","Synthetic progress","photoIds",List.of(progress)),UUID.randomUUID().toString(),200);
            var repair=getAs(demo,"repairs/cases/"+id,200);
            postAs(demo,"repairs/cases/"+id+"/completion",Map.of("expectedVersion",repair.path("version").asInt(),"assignmentVersion",3,"photoIds",List.of(completion)),UUID.randomUUID().toString(),200);
            getAs(demo,"funds/cases/"+id,200);

        }
        postAs(demo,"notifications/read-all",Map.of(),UUID.randomUUID().toString(),200);
        assertThat(getAs(demo,"notifications/unread-count",200).path("count").asInt()).isZero();
        assertThat(getAs(normal,"notifications/unread-count",200).path("count").asInt()).isPositive();
        fixture(foreign);
        assertThat(getAs(demo,"notifications/unread-count",200).path("count").asInt()).isEqualTo(1);
        assertThat(db.queryForObject("SELECT shop_id FROM shop_account WHERE user_id=90000001",Long.class)).isEqualTo(own);
        assertThat(db.queryForObject("SELECT count(*) FROM audit_log WHERE actor_id=90000001 AND action='QUOTE_RAW_SUBMIT'",Long.class)).isEqualTo(2);
        getAs(demo,"admin/users",403);
        UUID draft=UUID.randomUUID();db.update("INSERT INTO work_order(id,current_responsible_id,created_by,updated_by) VALUES(?,?,?,?)",draft,admin,admin,admin);
        getAs(demo,"work-orders/"+draft,403);
        assertThat(getAs(demo,"work-orders?size=100",200).path("total").asInt()).isEqualTo(3);
        db.update("UPDATE app_user SET enabled=false WHERE id=90000001");getAs(demo,"work-orders",401);
    }
}

