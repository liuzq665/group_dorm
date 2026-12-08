package com.dorm.platform;

import com.dorm.platform.common.*;
import com.dorm.platform.security.*;
import com.dorm.platform.repair.service.RepairService;
import com.dorm.platform.stay.service.StayService;
import com.dorm.platform.system.service.ManagementService;
import com.dorm.platform.file.service.FileService;
import com.dorm.platform.notice.service.NoticeService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.annotation.Transactional;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties={
 "spring.datasource.url=jdbc:mysql://localhost:3306/dorm_platform_test?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false",
 "workflow.delay-ms=3600000", "system-task.delay-ms=3600000", "notification-delivery.delay-ms=3600000", "notifications.sms.url=", "notifications.sms.token=", "notifications.wechat.app-id=", "notifications.wechat.app-secret=", "notifications.wechat.template-id=", "backup.database=dorm_platform_test", "dorm.file.storage-dir=target/test-uploads"})
@AutoConfigureMockMvc @Transactional
class WorkflowIntegrationTest {
 @Autowired RepairService repair; @Autowired StayService stay; @Autowired ManagementService management;
 @Autowired FileService files; @Autowired NoticeService notice; @Autowired SqlStore db;
 @Autowired MockMvc mvc; @Autowired ObjectMapper json;
 @Autowired com.dorm.platform.system.service.SystemTaskService tasks;
 @Autowired com.dorm.platform.repair.service.RepairWorkCalendar workCalendar;
 final List<java.nio.file.Path> uploadedTestFiles=new ArrayList<>();
 final CurrentUser student=new CurrentUser(1,"student1","Student","STUDENT");
 final CurrentUser manager=new CurrentUser(2,"manager1","Manager","DORM_MANAGER");
 final CurrentUser worker=new CurrentUser(3,"repair1","Worker","REPAIRER");
 final CurrentUser admin=new CurrentUser(4,"admin","Admin","ADMIN");
 String studentNo(){return String.format(Locale.ROOT,"%010d",Math.floorMod(UUID.randomUUID().getLeastSignificantBits(),10_000_000_000L));}
 String employeeNo(String prefix){return prefix+String.format(Locale.ROOT,"%06d",Math.floorMod(UUID.randomUUID().getLeastSignificantBits(),1_000_000L));}
 @AfterEach void removeUploadedTestFiles()throws Exception{for(var path:uploadedTestFiles)java.nio.file.Files.deleteIfExists(path);uploadedTestFiles.clear();try(var paths=java.nio.file.Files.list(java.nio.file.Path.of("target/test-uploads"))){for(var path:paths.toList())java.nio.file.Files.deleteIfExists(path);}catch(java.nio.file.NoSuchFileException ignored){}}
 @Test void messageQueriesWorkForEveryRoleAndRespectRecipients(){
  String title="Private notice "+UUID.randomUUID();
  notice.sendFrom(admin,List.of(student.id()),title,"Student only");
  for(var user:List.of(admin,manager,worker,student))for(String sender:List.of("ALL","SYSTEM","ADMIN","DORM_MANAGER","MINE"))for(String read:List.of("","read","unread"))assertDoesNotThrow(()->notice.list(user,Map.of("sender",sender,"read",read)));
  assertTrue(notice.list(student,Map.of()).stream().anyMatch(row->title.equals(row.get("title"))));
  for(var user:List.of(manager,worker))assertFalse(notice.list(user,Map.of()).stream().anyMatch(row->title.equals(row.get("title"))));
 }
 @Test void editingStudentCanKeepOrChangeAccommodationBed(){
  String account="bed-edit-"+UUID.randomUUID(),studentNo=studentNo();long id=management.saveUser(admin,null,Map.of("account",account,"studentNo",studentNo,"realName","Bed Edit","gender","MALE","roleCode","STUDENT","password","123456"));
  var beds=db.rows("SELECT bd.bed_id FROM bed bd JOIN dorm_room r ON r.room_id=bd.room_id JOIN building b ON b.building_id=r.building_id WHERE bd.management_status='AVAILABLE' AND b.gender_limit IN ('男生','混合') AND bd.bed_id NOT IN (SELECT bed_id FROM v_accommodation_current) ORDER BY bd.bed_id");
  long first=Input.id(beds.get(0).get("bed_id")),second=Input.id(beds.get(1).get("bed_id"));
  var edit=Map.<String,Object>of("account",account,"studentNo",studentNo,"realName","Bed Edit","roleCode","STUDENT","bedId",first);
  management.saveUser(admin,id,edit);long assignmentCount=db.count("SELECT COUNT(*) FROM accommodation_assignment WHERE student_id=?",id);
  management.saveUser(admin,id,edit);assertEquals(assignmentCount,db.count("SELECT COUNT(*) FROM accommodation_assignment WHERE student_id=?",id));
  management.saveUser(admin,id,Map.of("account",account,"studentNo",studentNo,"realName","Bed Edit","roleCode","STUDENT","bedId",second));
  assertEquals(second,Input.id(db.one("SELECT bed_id FROM v_accommodation_current WHERE student_id=?",id).get("bed_id")));
  assertEquals(1L,db.count("SELECT COUNT(*) FROM accommodation_assignment WHERE student_id=? AND check_out_date IS NULL",id));
 }
 @Test void exportTaskCanRunAndPendingTaskCanCancel(){long task=Input.id(tasks.create(admin,Map.of("taskType","EXPORT","businessType","users")).get("taskId"));assertEquals("WAITING",tasks.dataTask(admin,task).get("task_status"));tasks.runWaiting();assertEquals("SUCCESS",tasks.dataTask(admin,task).get("task_status"));assertEquals(1L,db.count("SELECT COUNT(*) FROM import_export_task_file WHERE task_id=? AND file_purpose='OUTPUT'",task));assertThrows(BizException.class,()->tasks.cancel(admin,task));long pending=Input.id(tasks.create(admin,Map.of("taskType","EXPORT","businessType","users")).get("taskId"));tasks.cancel(admin,pending);assertEquals("CANCELLED",tasks.dataTask(admin,pending).get("task_status"));assertEquals(403,assertThrows(BizException.class,()->tasks.dataTask(student,task)).status());}
 @Test void accommodationAssignmentRejectsBedsForAnotherGender(){
  String account="female-bed-"+UUID.randomUUID();long studentId=management.saveUser(admin,null,Map.of("account",account,"studentNo",studentNo(),"realName","Female Student","gender","FEMALE","roleCode","STUDENT","password","123456"));
  long maleBed=Input.id(db.one("SELECT bd.bed_id FROM bed bd JOIN dorm_room r ON r.room_id=bd.room_id JOIN building b ON b.building_id=r.building_id WHERE b.gender_limit='男生' AND bd.management_status='AVAILABLE' AND bd.bed_id NOT IN (SELECT bed_id FROM v_accommodation_current) ORDER BY bd.bed_id LIMIT 1").get("bed_id"));
  assertThrows(BizException.class,()->management.assign(admin,Map.of("studentId",studentId,"bedId",maleBed)));
  assertEquals(0L,db.count("SELECT COUNT(*) FROM accommodation_assignment WHERE student_id=?",studentId));
 }
 @Test void staffCreationAndConfigurationStoreSelectedScopes(){
  long managerId=management.saveUser(admin,null,Map.of("account","scope-manager-"+UUID.randomUUID(),"employeeNo",employeeNo("DM"),"realName","Scoped Manager","roleCode","DORM_MANAGER","password","123456","buildingId",3));
  long workerId=management.saveUser(admin,null,Map.of("account","scope-worker-"+UUID.randomUUID(),"employeeNo",employeeNo("RP"),"realName","Scoped Worker","roleCode","REPAIRER","password","123456","buildingIds",List.of(1),"workTypeIds",List.of(1),"onDuty",true));
  assertEquals(1L,db.count("SELECT COUNT(*) FROM manager_building_scope WHERE manager_user_id=? AND building_id=3",managerId));
  assertEquals(1L,db.count("SELECT COUNT(*) FROM repairer_building_scope WHERE repairer_user_id=? AND building_id=1",workerId));
  assertEquals(1L,db.count("SELECT COUNT(*) FROM repairer_work_type WHERE repairer_user_id=? AND work_type_id=1",workerId));
  var config=management.config(admin);var worker=((List<Map<String,Object>>)config.get("workers")).stream().filter(x->Input.id(x.get("repairer_user_id"))==workerId).findFirst().orElseThrow();
  assertEquals("Scoped Worker",worker.get("real_name"));assertNotNull(worker.get("employee_no"));
  var settings=Map.<String,Object>of("onDuty",true,"buildingIds",List.of(2),"workTypeIds",List.of(2));
  long previous=db.count("SELECT MAX(message_id) FROM site_message");
  management.worker(admin,workerId,settings);
  management.worker(admin,workerId,settings);
  var changes=db.rows("SELECT m.content FROM site_message m JOIN message_receipt r USING(message_id) WHERE m.message_id>? AND r.user_id=? AND m.title='维修负责范围已调整'",previous,workerId);
  assertEquals(1,changes.size());
  String change=changes.get(0).get("content").toString();
  assertTrue(change.contains("负责楼栋由") && change.contains("负责工种由"));
 }
 Map<String,Object> body(){return new HashMap<>(Map.of("title","Integration repair","description","Socket broken","categoryId",2));}
 @Test void editingDraftReplacesFaultPhotosWithFinalSelection(){long first=photo(student),second=photo(student),third=photo(student);var createBody=body();createBody.put("fileIds",List.of(first,second));long order=Input.id(repair.create(student,createBody).get("orderId"));assertEquals(2L,db.count("SELECT COUNT(*) FROM repair_attachment WHERE order_id=? AND purpose='FAULT'",order));var editBody=body();editBody.put("fileIds",List.of(second,third));repair.edit(student,order,editBody);var selected=((List<Map<String,Object>>)repair.detail(student,order).get("files")).stream().filter(file->"FAULT".equals(file.get("purpose"))).map(file->Input.id(file.get("file_id"))).collect(java.util.stream.Collectors.toSet());assertEquals(Set.of(second,third),selected);repair.edit(student,order,body());assertEquals(selected,((List<Map<String,Object>>)repair.detail(student,order).get("files")).stream().filter(file->"FAULT".equals(file.get("purpose"))).map(file->Input.id(file.get("file_id"))).collect(java.util.stream.Collectors.toSet()));}
 @Test void unassignedStudentCanReadEmptyAccommodation(){long id=management.saveUser(admin,null,Map.of("account","unassigned-"+UUID.randomUUID(),"studentNo",studentNo(),"realName","New","gender","OTHER","roleCode","STUDENT","password","123456"));var user=new CurrentUser(id,"new","New","STUDENT");assertTrue(management.homes(user,false).isEmpty());assertTrue(management.roommates(user).isEmpty());assertTrue(management.roommates(student).stream().noneMatch(x->"A".equals(x.get("bed_no"))));}
 @Test void studentNumberIsRequiredUniqueAndSearchable(){Map<String,Object> data=new HashMap<>();data.put("account","numbered-"+UUID.randomUUID());data.put("realName","Numbered");data.put("roleCode","STUDENT");data.put("password","123456");assertThrows(BizException.class,()->management.saveUser(admin,null,data));String studentNo=studentNo();var complete=new HashMap<String,Object>(data);complete.put("studentNo",studentNo);complete.put("gender","FEMALE");long user=management.saveUser(admin,null,complete);assertEquals(1L,db.count("SELECT COUNT(*) FROM student WHERE student_id=? AND student_no=? AND student_name='Numbered' AND gender='FEMALE'",user,studentNo));assertEquals(1L,db.count("SELECT COUNT(*) FROM v_user_identity WHERE user_id=? AND real_name='Numbered'",user));assertEquals(0L,db.count("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='sys_user' AND column_name='real_name'"));var duplicate=new HashMap<String,Object>(data);duplicate.put("account","duplicate-"+UUID.randomUUID());duplicate.put("studentNo",studentNo);duplicate.put("gender","FEMALE");assertThrows(BizException.class,()->management.saveUser(admin,null,duplicate));var filtered=management.users(admin,Map.of("roleCode","STUDENT","studentNo",studentNo,"realName","Numbered"));assertEquals(1,filtered.size());assertEquals(user,Input.id(filtered.get(0).get("user_id")));}
 @Test void studentProfileUsesSharedPrimaryKeyAndBusinessForeignKeys(){assertEquals(0L,db.count("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='sys_user' AND table_type='BASE TABLE'"));assertEquals(1L,db.count("SELECT COUNT(*) FROM student s JOIN v_user_identity i ON i.user_id=s.student_id WHERE s.student_id=? AND i.real_name=s.student_name",student.id()));assertEquals(1L,db.count("SELECT COUNT(*) FROM person p JOIN student s ON s.student_id=p.person_id WHERE p.person_id=?",student.id()));assertEquals(3L,db.count("SELECT COUNT(*) FROM information_schema.key_column_usage WHERE table_schema=DATABASE() AND referenced_table_name='student' AND column_name='student_id' AND table_name IN ('accommodation_assignment','repair_order','stay_application')"));assertEquals(0L,db.count("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='repair_evaluation' AND column_name='student_id'"));long user=management.saveUser(admin,null,Map.of("account","role-change-"+UUID.randomUUID(),"studentNo",studentNo(),"realName","Role Change","gender","OTHER","roleCode","STUDENT","password","123456"));assertThrows(BizException.class,()->management.saveUser(admin,user,Map.of("account","role-change","realName","Role Change","roleCode","ADMIN","password","")));assertEquals(1L,db.count("SELECT COUNT(*) FROM student WHERE student_id=?",user));assertEquals(1L,db.count("SELECT COUNT(*) FROM v_user_identity WHERE user_id=? AND role_code='STUDENT'",user));}
 @Test void academicStructureFlowsIntoStudentProfileAndFilters(){long department=management.academicResource(admin,"departments",null,Map.of("code","D-"+UUID.randomUUID(),"name","工程学院","enabled",true));long major=management.academicResource(admin,"majors",null,Map.of("departmentId",department,"code","M-"+UUID.randomUUID(),"name","软件工程","enabled",true));long classId=management.academicResource(admin,"classes",null,Map.of("majorId",major,"code","C-"+UUID.randomUUID(),"name","软件工程1班","enrollmentYear","2024","enabled",true));long id=management.saveUser(admin,null,Map.of("account","academic-"+UUID.randomUUID(),"studentNo",studentNo(),"realName","Academic Student","gender","FEMALE","birthDate","2005-04-12","classId",classId,"enrollmentStatus","ENROLLED","roleCode","STUDENT","password","123456"));var rows=management.users(admin,Map.of("roleCode","STUDENT","departmentId",Long.toString(department),"majorId",Long.toString(major),"classId",Long.toString(classId),"enrollmentStatus","ENROLLED","keyword","Academic Student"));assertEquals(1,rows.size());assertEquals("工程学院",rows.get(0).get("department_name"));assertEquals("2024级",rows.get(0).get("grade"));var detail=management.userDetail(admin,id);assertEquals("软件工程1班",detail.get("class_name"));assertEquals("2005-04-12",detail.get("birth_date").toString());assertEquals(0L,db.count("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='student' AND column_name IN ('department_id','major_id','enrollment_year')"));}
 @Test void eachStaffRoleStoresPersonnelFieldsOutsideAuthenticationTable(){String managerNo=employeeNo("DM"),repairerNo=employeeNo("RP"),adminNo=employeeNo("SA");long managerId=management.saveUser(admin,null,Map.of("account","manager-profile-"+UUID.randomUUID(),"employeeNo",managerNo,"realName","Manager Profile","gender","FEMALE","birthDate","1988-02-03","hireDate","2015-09-01","roleCode","DORM_MANAGER","password","123456"));long repairerId=management.saveUser(admin,null,Map.of("account","repair-profile-"+UUID.randomUUID(),"employeeNo",repairerNo,"realName","Repair Profile","gender","MALE","birthDate","1990-03-04","hireDate","2016-10-01","roleCode","REPAIRER","password","123456"));long adminId=management.saveUser(admin,null,Map.of("account","admin-profile-"+UUID.randomUUID(),"employeeNo",adminNo,"realName","Admin Profile","gender","OTHER","birthDate","1985-05-06","hireDate","2012-08-01","roleCode","ADMIN","password","123456"));assertEquals(1L,db.count("SELECT COUNT(*) FROM dorm_manager_profile WHERE manager_user_id=? AND employee_no=? AND hire_date='2015-09-01'",managerId,managerNo));assertEquals(1L,db.count("SELECT COUNT(*) FROM repairer_profile WHERE repairer_user_id=? AND employee_no=? AND hire_date='2016-10-01'",repairerId,repairerNo));assertEquals(1L,db.count("SELECT COUNT(*) FROM system_admin_profile WHERE admin_user_id=? AND employee_no=? AND hire_date='2012-08-01'",adminId,adminNo));assertEquals(0L,db.count("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='sys_user' AND table_type='BASE TABLE'"));}
 @Test void adminPersonalProfileUpdatesRoleSpecificDetails(){management.profile(admin,Map.of("realName","Updated Admin","gender","OTHER","birthDate","1985-05-06","employeeNo","SA123456","hireDate","2012-08-01","phone","13800009999"));var profile=management.profile(admin);assertEquals("Updated Admin",profile.get("real_name"));assertEquals("SA123456",profile.get("employee_no"));assertEquals("13800009999",profile.get("phone"));}
 @Test void adminUserSearchAndDetailHttpEndpoints(){try{String account="http-student-"+UUID.randomUUID();String studentNo=studentNo();long user=management.saveUser(admin,null,Map.of("account",account,"studentNo",studentNo,"realName","HTTP Student","gender","MALE","roleCode","STUDENT","password","123456"));String login=mvc.perform(post("/api/v1/auth/login").contentType("application/json").content("{\"loginAccount\":\"admin\",\"password\":\"123456\"}")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();String token=json.readTree(login).path("data").path("token").asText();String filtered=mvc.perform(get("/api/v1/admin/users").param("roleCode","STUDENT").param("studentNo",studentNo).param("keyword",account).header("Authorization","Bearer "+token)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertEquals(studentNo,json.readTree(filtered).path("data").get(0).path("student_no").asText());String detail=mvc.perform(get("/api/v1/admin/users/"+user).header("Authorization","Bearer "+token)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertEquals(studentNo,json.readTree(detail).path("data").path("student_no").asText());}catch(Exception e){throw new AssertionError(e);}}
 @Test void accountDetailsExposeRoleSpecificBusinessData(){var studentDetail=management.userDetail(admin,1);assertEquals("STUDENT",studentDetail.get("role_code"));assertTrue(studentDetail.containsKey("accommodationHistory"));assertFalse(studentDetail.containsKey("password_hash"));var managerDetail=management.userDetail(admin,2);assertTrue(managerDetail.containsKey("pendingRepairCount"));assertTrue(managerDetail.containsKey("pendingStayCount"));var repairerDetail=management.userDetail(admin,3);assertTrue(repairerDetail.containsKey("repairSummary"));assertFalse(((List<?>)repairerDetail.get("repairs")).isEmpty());}
 @Test void editingManagerAccountPreservesItsSingleConfiguredBuilding(){long id=management.saveUser(admin,null,Map.of("account","scope-preserved","employeeNo",employeeNo("DM"),"realName","Scope","roleCode","DORM_MANAGER","password","123456"));management.managerScope(admin,id,Map.of("buildingId",3));management.saveUser(admin,id,Map.of("account","scope-preserved","realName","Updated","roleCode","DORM_MANAGER","password",""));assertEquals(1L,db.count("SELECT COUNT(*) FROM manager_building_scope WHERE manager_user_id=? AND building_id=3",id));assertThrows(BizException.class,()->management.managerScope(admin,id,Map.of("buildingId",1)));assertEquals(1L,db.count("SELECT COUNT(*) FROM manager_building_scope WHERE manager_user_id=? AND building_id=3",id));management.managerScope(admin,id,Map.of("buildingId",2));assertEquals(1L,db.count("SELECT COUNT(*) FROM manager_building_scope WHERE manager_user_id=?",id));assertEquals(1L,db.count("SELECT COUNT(*) FROM manager_building_scope WHERE manager_user_id=? AND building_id=2",id));}
 @Test void deletingHistoricalRepairerDisablesAndRemovesFromDuty(){assertFalse(management.deleteUser(admin,3));assertEquals(0L,db.count("SELECT enabled FROM repairer_profile WHERE repairer_user_id=3"));assertEquals(0L,db.count("SELECT on_duty FROM repairer_profile WHERE repairer_user_id=3"));}
 @Test void deletingAccountWithoutBusinessHistoryPhysicallyRemovesIt(){long id=management.saveUser(admin,null,Map.of("account","temporary-"+UUID.randomUUID(),"employeeNo",employeeNo("SA"),"realName","Temporary","roleCode","ADMIN","password","123456"));assertTrue(management.deleteUser(admin,id));assertEquals(0L,db.count("SELECT COUNT(*) FROM person WHERE person_id=?",id));}
 @Test void dormManagerEvaluationDashboardIsRestrictedToManagedBuildings(){var stats=repair.managerEvaluationAnalysis(manager,"all");long expected=db.count("SELECT COUNT(*) FROM repair_evaluation e JOIN repair_order o ON o.order_id=e.order_id JOIN dorm_room r ON r.room_id=o.room_id WHERE r.building_id IN (SELECT building_id FROM manager_building_scope WHERE manager_user_id=?)",manager.id());long actual=0;for(Object row:(List<?>)stats.get("repairers"))actual+=Input.id(((Map<?,?>)row).get("total"));assertEquals(expected,actual);assertThrows(BizException.class,()->repair.managerEvaluationAnalysis(worker,"all"));}
 @Test void repairerDashboardStatsOnlyCountAssignedWorkAndRatings(){var stats=repair.repairerStats(worker,null,null,null,null);var counts=(Map<?,?>)stats.get("recordCounts");var rating=(Map<?,?>)stats.get("ratingSummary");assertEquals(db.count("SELECT COUNT(*) FROM repair_dispatch WHERE repairer_user_id=? AND dispatch_status='REJECTED'",worker.id()),((Number)counts.get("rejected")).longValue());assertEquals(db.count("SELECT COUNT(*) FROM repair_evaluation e JOIN repair_result r ON r.order_id=e.order_id WHERE r.repairer_user_id=?",worker.id()),((Number)rating.get("evaluationCount")).longValue());assertFalse(((List<?>)stats.get("availableYears")).isEmpty());}
 @Test void managerDashboardStatisticsAreScopedToManagedBuildings(){var analysis=stay.dashboardAnalysis(manager,"all","all",null);long expected=db.count("SELECT COUNT(*) FROM (SELECT b.academic_year,a.student_id,a.building_id FROM stay_application a JOIN stay_batch b ON b.batch_id=a.batch_id WHERE a.current_status IN ('APPROVED','COMPLETED') AND a.building_id IN (SELECT building_id FROM manager_building_scope WHERE manager_user_id=?) GROUP BY b.academic_year,a.student_id,a.building_id) scoped",manager.id());long actual=0;for(Object row:(List<?>)analysis.get("rows"))actual+=Input.id(((Map<?,?>)row).get("total"));assertEquals(expected,actual);assertNotNull(management.accommodationStats(manager));assertEquals(12,repair.monthlyStats(manager).size());assertEquals(12,stay.monthlyStats(manager).size());assertEquals(403,assertThrows(BizException.class,()->stay.dashboardAnalysis(student,"all","all",null)).status());}
 @Test void stayDashboardCountsPeopleNotApplications()throws Exception{var controller=new com.dorm.platform.system.controller.ManagementController(management,repair,stay,notice,files);long before=((Number)((Map<?,?>)controller.dashboard(manager,0).data()).get("stayApproved")).longValue();boolean alreadyApproved=stay.list(manager).stream().anyMatch(x->Input.id(x.get("student_id"))==1&&"APPROVED".equals(x.get("current_status")));for(int i=0;i<2;i++){long b=batch();publish(b);long a=application(b);stay.submit(student,a);stay.lock(manager,a,true);stay.review(manager,a,Map.of("pass",true));}long after=((Number)((Map<?,?>)controller.dashboard(manager,0).data()).get("stayApproved")).longValue();assertEquals(before+(alreadyApproved?0:1),after);}
 long create(){long id=Input.id(repair.create(student,body()).get("orderId"));repair.submit(student,id);return id;}
 Map<String,Object> order(long id){return repair.detail(student,id);}
 String state(long id){return order(id).get("current_status").toString();}
 @Test void cancelledRepairCanBeResubmittedWithTheSameOrder(){long id=create();long versions=db.count("SELECT COUNT(*) FROM repair_submission_version WHERE order_id=?",id);repair.cancel(student,id);repair.resubmit(student,id);assertEquals("PENDING_REVIEW",state(id));assertEquals(versions+1,db.count("SELECT COUNT(*) FROM repair_submission_version WHERE order_id=?",id));assertNull(order(id).get("archive_reason"));}
 @Test void studentCanReadOnlyTheirEvaluationRecords()throws Exception{long id=create(),building=Input.id(order(id).get("building_id")),managerId=Input.id(db.one("SELECT manager_user_id FROM manager_building_scope WHERE building_id=? ORDER BY manager_user_id LIMIT 1",building).get("manager_user_id"));var scopedManager=new CurrentUser(managerId,"manager","Manager","DORM_MANAGER");repair.review(scopedManager,id,Map.of("pass",true,"urgent",true));long workerId=Input.id(order(id).get("repairer_user_id"));var scopedWorker=new CurrentUser(workerId,"repairer","Repairer","REPAIRER");repair.decision(scopedWorker,id,Map.of("accept",true));repair.result(scopedWorker,id,Map.of("result","Evaluation list repair","fileIds",List.of(photo(scopedWorker))));repair.confirm(student,id,Map.of("score",4,"comment","Evaluation list regression"));var evaluations=repair.evaluations(student);var evaluation=evaluations.stream().filter(row->Input.id(row.get("order_id"))==id).findFirst().orElseThrow();assertEquals("Evaluation list regression",evaluation.get("comment"));assertEquals(4,((Number)evaluation.get("score")).intValue());assertThrows(BizException.class,()->repair.evaluations(worker));}
 long photo(CurrentUser user){try{byte[] png=Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=");long id=Input.id(files.upload(user,new MockMultipartFile("file","evidence.png","image/png",png)).get("fileId"));uploadedTestFiles.add(java.nio.file.Path.of("target/test-uploads",db.one("SELECT storage_name FROM file_resource WHERE file_id=?",id).get("storage_name").toString()));return id;}catch(Exception e){throw new IllegalStateException(e);}}
 long accepted(){long id=create();repair.review(manager,id,Map.of("pass",true));assertEquals("PENDING_ACCEPT",state(id));repair.decision(worker,id,Map.of("accept",true));return id;}
 void complete(long id)throws Exception{repair.result(worker,id,Map.of("result","Repaired and tested","fileIds",List.of(photo(worker))));}
 long batch(){String unique=UUID.randomUUID().toString();return Input.id(stay.configure(admin,null,Map.of("batchCode",unique,"batchName","Holiday batch "+unique,"academicYear",LocalDate.now().getYear(),"vacationType","SUMMER","openStartDate",LocalDate.now().plusDays(1).toString(),"openEndDate",LocalDate.now().plusDays(30).toString(),"instructions","Please submit the required stay information.")).get("batchId"));}
 void publish(long b){stay.publish(admin,b,Map.of());stay.configureBuildingRule(manager,b,Map.of("buildingId",1,"applicationDeadline",LocalDateTime.now().plusHours(1).toString(),"autoLock",true));}
 Map<String,Object> stayBody(long b){return Map.of("batchId",b,"reason","Study","fileIds",List.of(photo(student)),"dateRanges",List.of(Map.of("startDate",LocalDate.now().plusDays(2).toString(),"endDate",LocalDate.now().plusDays(4).toString()),Map.of("startDate",LocalDate.now().plusDays(6).toString(),"endDate",LocalDate.now().plusDays(8).toString())));}
 long application(long b){return Input.id(stay.save(student,stayBody(b)).get("applicationId"));}
 String stayState(long a){return db.one("SELECT current_status FROM stay_application WHERE application_id=?",a).get("current_status").toString();}
 String token(String loginAccount)throws Exception{String response=mvc.perform(post("/api/v1/auth/login").contentType("application/json").content(json.writeValueAsString(Map.of("loginAccount",loginAccount,"password","123456")))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();return json.readTree(response).path("data").path("token").asText();}
 @Test void allFourRolesCompleteRepairWorkflowThroughHttpApi()throws Exception{String studentToken=token("student1"),managerToken=token("manager1"),repairerToken=token("repair1"),adminToken=token("admin");String created=mvc.perform(post("/api/v1/repair-orders").header("Authorization","Bearer "+studentToken).contentType("application/json").content(json.writeValueAsString(body()))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();long id=Input.id(json.readTree(created).path("data").path("orderId").asLong());mvc.perform(post("/api/v1/repair-orders/"+id+"/submit").header("Authorization","Bearer "+studentToken)).andExpect(status().isOk());mvc.perform(post("/api/v1/repair-orders/"+id+"/review").header("Authorization","Bearer "+managerToken).contentType("application/json").content("{\"pass\":true}")).andExpect(status().isOk());assertEquals("PENDING_ACCEPT",state(id));mvc.perform(post("/api/v1/repair-orders/"+id+"/decision").header("Authorization","Bearer "+repairerToken).contentType("application/json").content("{\"accept\":true}")).andExpect(status().isOk());long evidence=photo(worker);mvc.perform(post("/api/v1/repair-orders/"+id+"/result").header("Authorization","Bearer "+repairerToken).contentType("application/json").content(json.writeValueAsString(Map.of("result","已修复并完成检查","fileIds",List.of(evidence))))).andExpect(status().isOk());mvc.perform(post("/api/v1/repair-orders/"+id+"/confirm").header("Authorization","Bearer "+studentToken).contentType("application/json").content("{\"score\":5,\"comment\":\"维修完成\"}")).andExpect(status().isOk());assertEquals("ARCHIVED",state(id));for(String roleToken:List.of(studentToken,managerToken,repairerToken,adminToken)){String response=mvc.perform(get("/api/v1/repair-orders/"+id).header("Authorization","Bearer "+roleToken)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertEquals(id,json.readTree(response).path("data").path("order_id").asLong());}String adminRows=mvc.perform(get("/api/v1/repair-history").header("Authorization","Bearer "+adminToken)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertTrue(adminRows.contains(order(id).get("order_no").toString()));}
 @Test void repairCalendarSnapshotsPeriodsAndExceptionsPerRuleVersion(){var before=management.config(admin);long oldRule=Input.id(((Map<?,?>)before.get("rule")).get("rule_id"));String date=LocalDate.now().plusDays(20).toString();management.saveCalendarException(admin,Map.of("calendarDate",date,"dayType","HOLIDAY","description","校历假期"));var configured=management.config(admin);Map<?,?> old=(Map<?,?>)configured.get("rule");var payload=new HashMap<String,Object>();for(String key:List.of("accept_minutes","normal_minutes","urgent_minutes","confirm_days","edit_days","review_minutes","near_minutes","review_escalation_minutes","reminder_repeat_minutes","manual_reminder_minutes","max_rework_count"))payload.put(key,old.get(key));payload.put("workPeriods",configured.get("workPeriods"));management.saveRule(admin,payload);long newRule=Input.id(((Map<?,?>)management.config(admin).get("rule")).get("rule_id"));assertTrue(newRule>oldRule);assertEquals(9L,db.count("SELECT COUNT(*) FROM repair_rule_work_period WHERE rule_id=?",newRule));assertEquals(1L,db.count("SELECT COUNT(*) FROM repair_calendar_exception_rule WHERE rule_id=? AND calendar_date=?",newRule,date));management.deleteCalendarException(admin,date);assertEquals(0L,db.count("SELECT COUNT(*) FROM repair_calendar_exception_rule WHERE rule_id=? AND calendar_date=?",newRule,date));assertEquals(1L,db.count("SELECT COUNT(*) FROM repair_calendar_exception_rule WHERE rule_id=? AND calendar_date=?",oldRule,date));}
 @Test void workCalendarAddsOnlyConfiguredMinutesAndKeepsUrgentTimeContinuous(){long ruleId=Input.id(db.one("SELECT rule_id FROM repair_rule ORDER BY rule_id DESC LIMIT 1").get("rule_id"));db.update("UPDATE repair_rule_work_period SET start_time='09:00:00',end_time='10:00:00',enabled=CASE WHEN segment_code='MORNING' THEN 1 ELSE 0 END WHERE rule_id=?",ruleId);LocalDateTime start=LocalDate.now().atTime(9,30),normalDeadline=workCalendar.addMinutes(ruleId,start,60,false),urgentDeadline=workCalendar.addMinutes(ruleId,start,60,true);assertEquals(LocalDate.now().plusDays(1).atTime(9,30),normalDeadline);assertEquals(start.plusMinutes(60),urgentDeadline);assertEquals(60,workCalendar.elapsedMinutes(ruleId,start,normalDeadline,false));}
 @Test void externalNotificationOptInIsHonestAndDefaultsOff()throws Exception{assertEquals(0L,db.count("SELECT COUNT(*) FROM user_notification_preference WHERE user_id=? AND enabled=1",student.id()));long before=db.count("SELECT COUNT(*) FROM notification_delivery");notice.send(List.of(student.id()),"Workflow reminder","Stored in the inbox");assertEquals(before,db.count("SELECT COUNT(*) FROM notification_delivery"));String token=token("student1");String response=mvc.perform(get("/api/v1/notifications/preferences").header("Authorization","Bearer "+token)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertFalse(json.readTree(response).path("data").path("smsConfigured").asBoolean());assertFalse(json.readTree(response).path("data").path("wechatConfigured").asBoolean());mvc.perform(put("/api/v1/notifications/preferences").header("Authorization","Bearer "+token).contentType("application/json").content("{\"smsEnabled\":true}")).andExpect(status().isBadRequest());}
 @Test void repairCompletesAcrossRoles()throws Exception{long id=accepted();assertThrows(BizException.class,()->repair.result(worker,id,Map.of("result","Missing photos")));complete(id);repair.confirm(student,id,Map.of("score",5,"comment","Good"));assertEquals("ARCHIVED",state(id));assertEquals(5,((Number)order(id).get("score")).intValue());assertTrue(notice.list(student).size()>0);}
 @Test void withdrawnStayCanSubmitAgain(){long b=batch();publish(b);long a=application(b);stay.submit(student,a);stay.withdraw(student,a);stay.submit(student,a);assertEquals("PENDING_REVIEW",stayState(a));}
 @Test void supplementAndRangeChangesAreReviewed(){long b=batch();publish(b);db.update("UPDATE stay_building_rule SET application_deadline=DATE_SUB(NOW(),INTERVAL 1 MINUTE) WHERE batch_id=?",b);var payload=new HashMap<>(stayBody(b));payload.put("studentId",1);payload.put("fileIds",List.of(photo(manager)));long a=Input.id(stay.supplement(manager,payload).get("applicationId"));assertEquals("LATE",db.one("SELECT source FROM stay_application WHERE application_id=?",a).get("source"));stay.review(admin,a,Map.of("pass",true));stay.configure(admin,b,Map.of("batchName","Changed","academicYear",LocalDate.now().getYear(),"vacationType","SUMMER","openStartDate",LocalDate.now().plusDays(10).toString(),"openEndDate",LocalDate.now().plusDays(30).toString(),"instructions","Changed"));assertEquals("APPROVED",stayState(a));}
 void isolateDispatchQueue(){
  db.update("UPDATE repair_order SET current_status='ARCHIVED' WHERE current_status IN ('PENDING_ASSIGN','PENDING_ACCEPT','ACCEPTED','DELAYED')");
  db.update("UPDATE repairer_profile SET on_duty=0 WHERE repairer_user_id<>?",worker.id());
 }
 @Test void maintenanceScopeAndWorkloadAreUsedForDispatch()throws Exception{isolateDispatchQueue();management.worker(admin,3,Map.of("onDuty",true,"maxActiveOrders",1,"workTypeIds",List.of(2),"buildingIds",List.of(1)));long active=create();repair.review(manager,active,Map.of("pass",true));assertEquals("PENDING_ACCEPT",state(active));repair.decision(worker,active,Map.of("accept",true));long queued=create();repair.review(manager,queued,Map.of("pass",true));assertEquals("PENDING_ASSIGN",state(queued));complete(active);repair.tick();assertEquals("PENDING_ACCEPT",state(queued));}
 @Test void completionImmediatelyFillsOnlyOneSlotWithTheHighestEligiblePriority() throws Exception {
  isolateDispatchQueue();
  management.worker(admin,worker.id(),Map.of("onDuty",true,"maxActiveOrders",5,"workTypeIds",List.of(2),"buildingIds",List.of(1)));
  long finishing=accepted();
  for(int i=0;i<4;i++){
   long pending=create();
   repair.review(manager,pending,Map.of("pass",true));
   assertEquals("PENDING_ACCEPT",state(pending));
  }
  long normal=create();
  repair.review(manager,normal,Map.of("pass",true));
  long urgent=create();
  repair.review(manager,urgent,Map.of("pass",true,"urgent",true));
  assertEquals("PENDING_ASSIGN",state(urgent));
  complete(finishing);
  assertEquals("PENDING_ACCEPT",state(urgent));
  assertEquals("PENDING_ASSIGN",state(normal));
  repair.tick();
  assertEquals("PENDING_ASSIGN",state(normal));
  assertEquals(1L,db.count("SELECT COUNT(*) FROM repair_dispatch WHERE order_id=? AND dispatch_status='PENDING'",urgent));
  assertEquals(5,repair.list(worker,Map.of("status","PENDING_ACCEPT"),false).size());
 }
 @Test void automaticDispatchCountsPendingAcceptInvitationsAndStopsAtCapacity(){isolateDispatchQueue();management.worker(admin,3,Map.of("onDuty",true,"maxActiveOrders",4,"workTypeIds",List.of(2),"buildingIds",List.of(1)));for(int i=0;i<4;i++){long active=create();repair.review(manager,active,Map.of("pass",true));assertEquals("PENDING_ACCEPT",state(active));repair.decision(worker,active,Map.of("accept",true));assertEquals("ACCEPTED",state(active));}long firstQueued=create();repair.review(manager,firstQueued,Map.of("pass",true));assertEquals("PENDING_ASSIGN",state(firstQueued));long secondQueued=create();repair.review(manager,secondQueued,Map.of("pass",true));assertEquals("PENDING_ASSIGN",state(secondQueued));management.worker(admin,3,Map.of("onDuty",true,"maxActiveOrders",5,"workTypeIds",List.of(2),"buildingIds",List.of(1)));assertEquals("PENDING_ACCEPT",state(firstQueued));assertEquals("PENDING_ASSIGN",state(secondQueued));assertEquals(5L,db.count("SELECT COUNT(DISTINCT order_id) FROM v_repair_order_dashboard WHERE repairer_user_id=? AND current_status IN ('PENDING_ACCEPT','ACCEPTED','DELAYED')",worker.id()));assertEquals(1L,db.count("SELECT COUNT(*) FROM repair_dispatch WHERE order_id=? AND dispatch_status='PENDING'",firstQueued));assertEquals(0L,db.count("SELECT COUNT(*) FROM repair_dispatch WHERE order_id=? AND dispatch_status='PENDING'",secondQueued));}
 @Test void repairRuleKeepsIndependentEditDeadline(){management.saveRule(admin,Map.of("accept_minutes",120,"normal_minutes",1440,"urgent_minutes",360,"confirm_days",7,"edit_days",1,"max_rework_count",0));var rule=(Map<?,?>)management.config(admin).get("rule");assertEquals(7L,Input.id(rule.get("confirm_days")));assertEquals(1L,Input.id(rule.get("edit_days")));}
 private long saveRuleWithDailyEveningEnd(String endTime){
  var config=management.config(admin);var current=(Map<?,?>)config.get("rule");var payload=new HashMap<String,Object>();
  for(String key:List.of("accept_minutes","normal_minutes","urgent_minutes","confirm_days","edit_days","review_minutes","near_minutes","review_escalation_minutes","reminder_repeat_minutes","manual_reminder_minutes"))payload.put(key,current.get(key));
  payload.put("max_rework_count",5);
  @SuppressWarnings("unchecked") var periods=(List<Map<String,Object>>)config.get("workPeriods");
  for(var period:periods)if("DAILY".equals(period.get("day_type"))&&"EVENING".equals(period.get("segment_code")))period.put("end_time",endTime);
  payload.put("workPeriods",periods);management.saveRule(admin,payload);
  return Input.id(db.one("SELECT MAX(rule_id) rule_id FROM repair_rule").get("rule_id"));
 }
 @Test void repairOrdersBindRuleVersionsWhenReviewRoundsStart()throws Exception{
  long draft=Input.id(repair.create(student,body()).get("orderId"));
  long firstRule=saveRuleWithDailyEveningEnd("21:30:00");
  assertEquals(workCalendar.schedule(firstRule),repair.detail(student,draft).get("workSchedule"));
  repair.submit(student,draft);
  assertEquals(firstRule,Input.id(db.one("SELECT rule_id FROM repair_order WHERE order_id=?",draft).get("rule_id")));

  long submitted=create();
  long secondRule=saveRuleWithDailyEveningEnd("23:30:00");
  for(var user:List.of(student,manager,worker)){
   assertEquals(workCalendar.schedule(secondRule),repair.catalog(user).get("workSchedule"));
  }
  assertTrue(repair.currentWorkSchedule().week().get(0).endsWith("23:30"));
  assertEquals(workCalendar.schedule(firstRule),repair.detail(manager,submitted).get("workSchedule"));
  assertEquals(firstRule,Input.id(db.one("SELECT rule_id FROM repair_order WHERE order_id=?",submitted).get("rule_id")));
  repair.cancel(student,submitted);repair.resubmit(student,submitted);
  assertEquals(secondRule,Input.id(db.one("SELECT rule_id FROM repair_order WHERE order_id=?",submitted).get("rule_id")));

  long returned=create();repair.review(manager,returned,Map.of("pass",false,"reason","请补充故障信息"));
  long thirdRule=saveRuleWithDailyEveningEnd("22:30:00");
  repair.edit(student,returned,body());repair.submit(student,returned);
  assertEquals(thirdRule,Input.id(db.one("SELECT rule_id FROM repair_order WHERE order_id=?",returned).get("rule_id")));

  long reworkOrder=create();
  repair.review(manager,reworkOrder,Map.of("pass",true,"urgent",true,"repairerUserId",worker.id()));
  repair.decision(worker,reworkOrder,Map.of("accept",true));complete(reworkOrder);
  long fourthRule=saveRuleWithDailyEveningEnd("23:00:00");
  repair.rework(student,reworkOrder,Map.of("reason","维修后仍存在问题"));
  assertEquals(fourthRule,Input.id(db.one("SELECT rule_id FROM repair_order WHERE order_id=?",reworkOrder).get("rule_id")));
 }
 @Test void repairReturnEditAndReworkCap()throws Exception{management.saveRule(admin,Map.of("accept_minutes",120,"normal_minutes",1440,"urgent_minutes",360,"confirm_days",7,"edit_days",7,"max_rework_count",0));long id=create();repair.review(manager,id,Map.of("pass",false,"reason","Clarify"));var b=body();b.put("description","Updated details");repair.edit(student,id,b);repair.submit(student,id);repair.review(manager,id,Map.of("pass",true));repair.decision(worker,id,Map.of("accept",true));complete(id);assertThrows(BizException.class,()->repair.rework(student,id,Map.of("reason","Still broken")));assertEquals(2L,db.count("SELECT COUNT(*) FROM repair_submission_version WHERE order_id=?",id));}
 @Test void foreignStayCannotBeReviewed(){long b=batch();publish(b);long a=application(b);stay.submit(student,a);long mgr=management.saveUser(admin,null,Map.of("account","isolated","employeeNo",employeeNo("DM"),"realName","Isolated","roleCode","DORM_MANAGER","password","123456"));management.managerScope(admin,mgr,Map.of("buildingId",2));var other=new CurrentUser(mgr,"isolated","Isolated","DORM_MANAGER");assertTrue(stay.list(other).isEmpty());assertEquals(403,assertThrows(BizException.class,()->stay.lock(other,a,true)).status());}
 @Test void delayedNoticesAreDeliveredOnce(){long before=db.count("SELECT COUNT(*) FROM message_receipt");notice.publish(admin,Map.of("title","Scheduled","content","Notification","targetRole","STUDENT","publishAt",LocalDateTime.now().plusHours(1).toString()));assertEquals(before,db.count("SELECT COUNT(*) FROM message_receipt"));long message=db.count("SELECT MAX(message_id) FROM site_message");long recipients=db.count("SELECT COUNT(*) FROM message_target WHERE message_id=?",message);db.update("UPDATE site_message SET publish_at=DATE_SUB(NOW(),INTERVAL 1 MINUTE) WHERE message_id=?",message);notice.deliver();notice.deliver();assertEquals(before+recipients,db.count("SELECT COUNT(*) FROM message_receipt"));}
 @Test void immediateNoticeIsVisibleBeforeSchedulerRuns(){long before=db.count("SELECT COUNT(*) FROM message_receipt WHERE user_id=1");notice.publish(admin,Map.of("title","Immediate","content","Visible now","targetRole","STUDENT"));assertEquals(before+1,db.count("SELECT COUNT(*) FROM message_receipt WHERE user_id=1"));}
 @Test void administratorCanSeeOwnPublishedMessagesEvenWhenUnreadFilterWasSelected(){String title="Own notice "+UUID.randomUUID();notice.publish(admin,Map.of("title",title,"content","Visible to publisher","targetRole","ADMIN"));assertTrue(notice.list(admin,Map.of("sender","MINE","read","unread")).stream().anyMatch(message->title.equals(message.get("title"))));}
 @Test void disabledAccountsLoseActiveSessions()throws Exception{String response=mvc.perform(post("/api/v1/auth/login").contentType("application/json").content("{\"loginAccount\":\"student1\",\"password\":\"123456\"}")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();String token=json.readTree(response).path("data").path("token").asText();management.enabled(admin,1,false);mvc.perform(get("/api/v1/auth/me").header("Authorization","Bearer "+token)).andExpect(status().isUnauthorized());}
 @Test void urgentApprovalDispatchesImmediatelyAndRepairerMustConfirm(){long id=create();repair.review(manager,id,Map.of("pass",true,"urgent",true));assertEquals("PENDING_ACCEPT",state(id));assertEquals("AUTO",db.one("SELECT dispatch_mode FROM repair_dispatch WHERE order_id=?",id).get("dispatch_mode"));repair.decision(worker,id,Map.of("accept",true));assertEquals("ACCEPTED",state(id));}
 @Test void managerCanApproveAndDirectlyAssignUrgentAndReworkOrders()throws Exception{
  long id=create();
  repair.review(manager,id,Map.of("pass",true,"urgent",true,"repairerUserId",worker.id()));
  assertEquals("PENDING_ACCEPT",state(id));
  assertEquals("MANUAL",db.one("SELECT dispatch_mode FROM repair_dispatch WHERE order_id=?",id).get("dispatch_mode"));
  repair.decision(worker,id,Map.of("accept",true));complete(id);
  repair.rework(student,id,Map.of("reason","Socket still loses power"));
  repair.review(manager,id,Map.of("pass",true,"repairerUserId",worker.id()));
  assertEquals("PENDING_ACCEPT",state(id));
  assertEquals(1,db.count("SELECT COUNT(*) FROM repair_dispatch WHERE order_id=? AND dispatch_status='PENDING'",id));
  assertEquals(0,db.count("SELECT COUNT(*) FROM repair_dispatch WHERE order_id=? AND dispatch_status='ACCEPTED'",id));
  assertEquals(1,((List<?>)order(id).get("resultHistory")).size());
  assertThrows(BizException.class,()->repair.review(manager,id,Map.of("pass",false,"reason","Unexpected return")));
 }
 @Test void autoDispatchTriesEachEligibleWorkerOnceThenKeepsOrderInPriorityQueue(){
  long id=create();repair.review(manager,id,Map.of("pass",true));assertThrows(BizException.class,()->repair.decision(worker,id,Map.of("accept",false)));
  int attempts=0;while("PENDING_ACCEPT".equals(state(id))&&attempts<12){long userId=Input.id(order(id).get("repairer_user_id"));repair.decision(new CurrentUser(userId,"repairer","Repairer","REPAIRER"),id,Map.of("accept",false,"reason","Unavailable"));attempts++;}
  assertEquals("PENDING_ASSIGN",state(id));assertEquals("DISPATCH_FAILED",order(id).get("manual_reason"));assertTrue(attempts>=1);assertTrue(Input.flag(order(id),"abnormal"));
  assertTrue(repair.list(worker).stream().anyMatch(x->Input.id(x.get("order_id"))==id));assertTrue(repair.candidates(manager,id).stream().anyMatch(row->Input.id(row.get("repairer_user_id"))==worker.id()));
  assertTrue(repair.dashboardStats(manager).stream().anyMatch(row->"PENDING_ASSIGN".equals(row.get("status"))&&((Number)row.get("total")).longValue()>0));
  String orderNo=String.valueOf(order(id).get("order_no"));
  assertTrue(notice.list(manager,Map.of()).stream().anyMatch(item->String.valueOf(item.get("title")).contains("本轮维修人员均未接手")&&String.valueOf(item.get("content")).contains(orderNo)));
  assertTrue(notice.list(admin,Map.of()).stream().anyMatch(item->String.valueOf(item.get("title")).contains("本轮维修人员均未接手")&&String.valueOf(item.get("content")).contains(orderNo)));
 }
 @Test void managerCanManuallyReinviteLocalRepairerAfterDispatchFailures(){
  isolateDispatchQueue();
  long overload=create();
  db.update("UPDATE repair_order SET current_status='PENDING_ASSIGN',manual_reason='OVERLOAD' WHERE order_id=?",overload);
  assertThrows(BizException.class,()->repair.dispatch(manager,overload,Map.of("repairerUserId",worker.id())));
  db.update("UPDATE repair_order SET current_status='ARCHIVED' WHERE order_id=?",overload);

  long id=create();
  repair.review(manager,id,Map.of("pass",true));
  assertEquals("PENDING_ACCEPT",state(id));
  repair.decision(worker,id,Map.of("accept",false,"reason","暂时无法接单"));
  assertEquals("PENDING_ASSIGN",state(id));
  assertEquals("DISPATCH_FAILED",order(id).get("manual_reason"));
  long queuedAt=db.count("SELECT UNIX_TIMESTAMP(assignment_queued_at) FROM repair_order WHERE order_id=?",id);
  assertTrue(repair.candidates(manager,id).stream().anyMatch(candidate->Input.id(candidate.get("repairer_user_id"))==worker.id()));

  repair.dispatch(manager,id,Map.of("repairerUserId",worker.id()));

  assertEquals("PENDING_ACCEPT",state(id));
  assertEquals("MANUAL",db.one("SELECT dispatch_mode FROM repair_dispatch WHERE order_id=? ORDER BY dispatch_id DESC LIMIT 1",id).get("dispatch_mode"));
  assertEquals(worker.id(),Input.id(order(id).get("repairer_user_id")));
  assertEquals(queuedAt,db.count("SELECT UNIX_TIMESTAMP(assignment_queued_at) FROM repair_order WHERE order_id=?",id));
 }
 @Test void twoAutoDispatchFailuresRaiseQueuePriorityBeforeTryingTheNextWorker(){for(int i=0;i<3;i++){long uid=management.saveUser(admin,null,Map.of("account","priorityworker"+i+UUID.randomUUID(),"employeeNo",employeeNo("RP"),"password","123456","realName","Worker","roleCode","REPAIRER"));management.worker(admin,uid,Map.of("onDuty",true,"workTypeIds",List.of(2),"buildingIds",List.of(1)));}long id=create();db.update("UPDATE repair_submission_version SET submitted_at=DATE_SUB(NOW(),INTERVAL 1 MINUTE) WHERE order_id=?",id);repair.review(manager,id,Map.of("pass",true));for(int i=0;i<2;i++){long userId=Input.id(order(id).get("repairer_user_id"));repair.decision(new CurrentUser(userId,"repairer","Repairer","REPAIRER"),id,Map.of("accept",false,"reason","Unavailable"));}assertTrue(Set.of("PENDING_ACCEPT","PENDING_ASSIGN").contains(state(id)));assertTrue(Input.id(order(id).get("dispatch_failure_count"))>=2);assertTrue(repair.list(manager).stream().anyMatch(row->Input.id(row.get("order_id"))==id&&Input.id(row.get("dispatch_failure_count"))>=2));}
 @Test void reworkQueueMovesAheadOfOrdinaryWhenARepairerBecomesAvailable()throws Exception{
  isolateDispatchQueue();
  management.worker(admin,worker.id(),Map.of("onDuty",true,"maxActiveOrders",1,"workTypeIds",List.of(2),"buildingIds",List.of(1)));
  long completedOrder=accepted();
  complete(completedOrder);
  long activeOrder=accepted();
  long ordinaryOrder=create();
  repair.review(manager,ordinaryOrder,Map.of("pass",true));
  assertEquals("PENDING_ASSIGN",state(ordinaryOrder));
  long reworkOrder=Input.id(repair.rework(student,completedOrder,Map.of("reason","The leak remains","fileIds",List.of(photo(student)))).get("orderId"));
  repair.review(manager,reworkOrder,Map.of("pass",true));
  assertEquals("PENDING_ASSIGN",state(reworkOrder));
  db.update("UPDATE repair_order SET assignment_queued_at=DATE_SUB(NOW(),INTERVAL 5 MINUTE) WHERE order_id=?",ordinaryOrder);
  db.update("UPDATE repair_order SET current_status='PENDING_ASSIGN',manual_reason='OVERLOAD',assignment_queued_at=NOW(),manual_since=NULL WHERE order_id=?",reworkOrder);
  complete(activeOrder);
  assertEquals("REPAIRED",state(activeOrder));
  assertEquals("PENDING_ACCEPT",state(reworkOrder));
  assertEquals("PENDING_ASSIGN",state(ordinaryOrder));
  repair.tick();
  assertEquals(1,db.count("SELECT COUNT(*) FROM repair_dispatch WHERE order_id=? AND dispatch_status='PENDING'",reworkOrder));
  assertEquals("PENDING_ACCEPT",state(reworkOrder));
  assertEquals("PENDING_ASSIGN",state(ordinaryOrder));
  assertThrows(BizException.class,()->repair.dispatch(manager,ordinaryOrder,Map.of("repairerUserId",worker.id())));
  // Old data can contain duplicate invitations for the same worker and order.
  db.update("INSERT INTO repair_dispatch(order_id,repairer_user_id,dispatch_mode,dispatch_status,accept_deadline) SELECT order_id,repairer_user_id,dispatch_mode,dispatch_status,accept_deadline FROM repair_dispatch WHERE order_id=? AND dispatch_status='PENDING'",reworkOrder);
  assertEquals(1,Input.id(management.profile(worker).get("active_orders")));
  assertEquals(1,Input.id(repair.repairerStats(worker,null,null,null,null).get("pendingAccept")));
 }
 @Test void delayApprovalUsesRequestedWorkMinutesAndRejectionKeepsOriginalDeadline()throws Exception{long id=accepted();String original=order(id).get("repair_deadline").toString();repair.delay(worker,id,Map.of("reason","Need parts","requestedMinutes",180,"fileIds",List.of(photo(worker))));assertEquals("DELAYED",state(id));repair.reviewDelay(manager,id,Map.of("pass",false,"reason","Use available parts"));assertEquals("ACCEPTED",state(id));assertEquals(original,order(id).get("repair_deadline").toString());assertThrows(BizException.class,()->repair.delay(worker,id,Map.of("reason","需要配件","requestedMinutes",60,"fileIds",List.of(photo(worker)))));repair.authorizeDelayRetry(manager,id);repair.delay(worker,id,Map.of("reason","Need parts","requestedMinutes",180,"fileIds",List.of(photo(worker))));repair.reviewDelay(manager,id,Map.of("pass",true));assertTrue(Input.time(order(id).get("repair_deadline")).isAfter(LocalDateTime.now().plusMinutes(150)));complete(id);}
 @Test void managerCanHandOverOverdueRepairWithinBuilding()throws Exception{
  long orderId=accepted();
  long replacement=management.saveUser(admin,null,Map.of("account","replacement-"+UUID.randomUUID(),"employeeNo",employeeNo("RP"),"password","123456","realName","Replacement","roleCode","REPAIRER"));
  management.worker(admin,replacement,Map.of("onDuty",true,"workTypeIds",List.of(2),"buildingIds",List.of(1)));
  var invitation=Map.<String,Object>of("repairerUserId",replacement,"note","原维修工已确认交接");
  assertThrows(BizException.class,()->repair.dispatch(manager,orderId,invitation));
  db.update("UPDATE repair_dispatch SET repair_deadline=DATE_SUB(NOW(),INTERVAL 1 MINUTE) WHERE order_id=?",orderId);
  db.update("DELETE FROM repairer_building_scope WHERE repairer_user_id=?",replacement);
  assertThrows(BizException.class,()->repair.dispatch(manager,orderId,invitation));
  assertTrue(repair.candidates(admin,orderId).stream().anyMatch(row->Input.id(row.get("repairer_user_id"))==replacement));
  repair.requestAdminDispatch(manager,orderId);
  assertEquals("ACCEPTED",state(orderId));
  management.worker(admin,replacement,Map.of("onDuty",true,"workTypeIds",List.of(2),"buildingIds",List.of(1)));
  var options=repair.candidates(manager,orderId);
  assertTrue(options.stream().anyMatch(row->Input.id(row.get("repairer_user_id"))==replacement));
  assertFalse(options.stream().anyMatch(row->Input.id(row.get("repairer_user_id"))==worker.id()));
  repair.dispatch(manager,orderId,invitation);
  assertEquals("PENDING_ACCEPT",state(orderId));
  assertEquals(1L,db.count("SELECT COUNT(*) FROM repair_dispatch WHERE order_id=? AND dispatch_status='HANDED_OVER' AND repairer_user_id=?",orderId,worker.id()));
  repair.decision(new CurrentUser(replacement,"replacement","Replacement","REPAIRER"),orderId,Map.of("accept",true));
  assertEquals("ACCEPTED",state(orderId));
  assertEquals(replacement,Input.id(order(orderId).get("repairer_user_id")));
 }
 @Test void confirmedOrdersAreIncludedInRepairHistoryInsteadOfWorkingQueue(){long id=accepted();db.update("UPDATE repair_order SET current_status='CONFIRMED' WHERE order_id=?",id);assertTrue(repair.list(manager,Map.of(),true).stream().anyMatch(row->Input.id(row.get("order_id"))==id));assertFalse(repair.list(manager,Map.of(),false).stream().anyMatch(row->Input.id(row.get("order_id"))==id));}
 @Test void repairTimeoutKeepsWorkInRepairAndPendingDelayCanStillBeReviewed()throws Exception{long id=accepted();repair.delay(worker,id,Map.of("reason","Parts","requestedMinutes",180,"fileIds",List.of(photo(worker))));db.update("UPDATE repair_dispatch SET repair_deadline=DATE_SUB(NOW(),INTERVAL 1 MINUTE) WHERE order_id=?",id);repair.tick();assertEquals("DELAYED",state(id));assertTrue(repair.list(manager,Map.of("status","DELAY_PENDING"),false).stream().anyMatch(row->Input.id(row.get("order_id"))==id));repair.reviewDelay(manager,id,Map.of("pass",true));assertEquals("DELAYED",state(id));assertEquals(worker.id(),Input.id(order(id).get("repairer_user_id")));assertEquals(0L,Input.id(order(id).get("repair_timeout_count")));}
 @Test void delaySupplementBelongsToTheCurrentRepairRound()throws Exception{
  long id=accepted();complete(id);
  repair.rework(student,id,Map.of("reason","问题仍存在","fileIds",List.of(photo(student))));
  repair.review(manager,id,Map.of("pass",true,"repairerUserId",worker.id()));
  repair.decision(worker,id,Map.of("accept",true));
  repair.delay(worker,id,Map.of("reason","需要更换配件","requestedMinutes",240,"fileIds",List.of(photo(worker))));
  repair.reviewDelay(manager,id,Map.of("requestUpdate",true,"reason","请估算更换配件所需时间"));
  assertThrows(BizException.class,()->repair.reviewDelay(manager,id,Map.of("pass",true)));
  repair.supplementDelay(worker,id,Map.of("requestedMinutes",45));
  assertThrows(BizException.class,()->repair.reviewDelay(manager,id,Map.of("requestUpdate",true,"reason","再次调整")));
  repair.reviewDelay(manager,id,Map.of("pass",true));
  var request=db.one("SELECT * FROM repair_delay_request WHERE order_id=?",id);
  assertEquals(240,Input.id(request.get("supplement_original_minutes")));
  assertEquals(45,Input.id(request.get("requested_minutes")));
  assertNotNull(request.get("expected_finish_at"));
 }
 @Test void lateResultCanBeReviewedAfterStudentConfirmation()throws Exception{
  long id=accepted();
  db.update("UPDATE repair_dispatch SET repair_deadline=DATE_SUB(NOW(),INTERVAL 1 HOUR) WHERE order_id=?",id);
  repair.delay(worker,id,Map.of("reason","需要替换配件","requestedMinutes",40,"fileIds",List.of(photo(worker))));
  complete(id);repair.confirm(student,id,Map.of("score",5));
  repair.reviewDelay(manager,id,Map.of("pass",true));
  assertEquals("ARCHIVED",state(id));
  assertEquals(1,db.count("SELECT COUNT(*) FROM repair_exception WHERE order_id=? AND exception_type='DELAYED_COMPLETION'",id));
  assertEquals(0,Input.id(order(id).get("repair_timeout_count")));
 }
 @Test void overdueDelayReviewRemainsInRepairAndCanBeApproved()throws Exception{long id=accepted();repair.delay(worker,id,Map.of("reason","Parts","requestedMinutes",180,"fileIds",List.of(photo(worker))));db.update("UPDATE repair_delay_request SET created_at=DATE_SUB(NOW(),INTERVAL 3 DAY) WHERE order_id=?",id);repair.tick();assertEquals("DELAYED",state(id));var pending=repair.list(manager,Map.of("status","DELAY_PENDING"),false).stream().filter(row->Input.id(row.get("order_id"))==id).findFirst().orElseThrow();assertTrue(Input.flag(pending,"review_overdue"));assertTrue(Input.flag(pending,"delay_approval_allowed"));repair.reviewDelay(manager,id,Map.of("pass",true));assertEquals("DELAYED",state(id));assertEquals("APPROVED",db.one("SELECT current_status FROM repair_delay_request WHERE order_id=?",id).get("current_status"));}
 @Test void failedManualInvitationsReturnToPriorityQueueWithOneCoordinatedRetry(){
  db.update("UPDATE repairer_profile SET on_duty=0 WHERE repairer_user_id<>?",worker.id());
  for(boolean timeout:List.of(false,true)){
   long id=create();
   db.update("UPDATE repair_order SET current_status='PENDING_ASSIGN',manual_reason='MANUAL_ONLY',assignment_queued_at=NOW() WHERE order_id=?",id);
   assertThrows(BizException.class,()->repair.dispatch(manager,id,Map.of("repairerUserId",worker.id())));
   repair.dispatch(admin,id,Map.of("repairerUserId",worker.id()));
   assertEquals("MANUAL",db.one("SELECT dispatch_mode FROM repair_dispatch WHERE order_id=?",id).get("dispatch_mode"));
   if(timeout){db.update("UPDATE repair_dispatch SET accept_deadline=DATE_SUB(NOW(),INTERVAL 1 MINUTE) WHERE order_id=?",id);repair.tick();}
   else repair.decision(worker,id,Map.of("accept",false,"reason","无法接单"));
   assertEquals("PENDING_ASSIGN",state(id));
   assertEquals("DISPATCH_FAILED",order(id).get("manual_reason"));
   assertEquals(1,repair.candidates(manager,id).size());
   repair.recordCoordination(manager,id,Map.of("note","已联系维修人员并确认可再尝试一次"));
   repair.requestAdminDispatch(manager,id);
   repair.requestAdminDispatch(manager,id);
   assertEquals(2L,db.count("SELECT COUNT(*) FROM repair_coordination_log WHERE order_id=?",id));
   assertEquals(1L,notice.list(admin,Map.of()).stream().filter(item->String.valueOf(item.get("title")).contains("宿管请求协调维修")&&String.valueOf(item.get("content")).contains(String.valueOf(order(id).get("order_no")))).count());
   repair.dispatch(manager,id,Map.of("repairerUserId",worker.id()));
   assertEquals("PENDING_ACCEPT",state(id));
   assertEquals(2,db.count("SELECT COUNT(*) FROM repair_dispatch WHERE order_id=? AND repairer_user_id=?",id,worker.id()));
   if(timeout){db.update("UPDATE repair_dispatch SET accept_deadline=DATE_SUB(NOW(),INTERVAL 1 MINUTE) WHERE order_id=?",id);repair.tick();}
   else repair.decision(worker,id,Map.of("accept",false,"reason","仍无法接单"));
   assertEquals("PENDING_ASSIGN",state(id));
   assertEquals("DISPATCH_FAILED",order(id).get("manual_reason"));
   repair.dispatch(manager,id,Map.of("repairerUserId",worker.id()));
   assertEquals(3,db.count("SELECT COUNT(*) FROM repair_dispatch WHERE order_id=?",id));
  }
 }
 @Test void reworkAutomaticallyQueuesAndMovesToAnotherRepairerAfterRefusal()throws Exception{long id=accepted();complete(id);long original=Input.id(order(id).get("repairer_user_id"));long alternate=management.saveUser(admin,null,Map.of("account","rework-fallback-"+UUID.randomUUID(),"employeeNo",employeeNo("RP"),"password","123456","realName","Fallback worker","roleCode","REPAIRER"));management.worker(admin,alternate,Map.of("onDuty",true,"workTypeIds",List.of(2),"buildingIds",List.of(1)));repair.rework(student,id,Map.of("reason","The leak remains","fileIds",List.of(photo(student))));repair.review(manager,id,Map.of("pass",true,"repairerUserId",original));assertEquals("PENDING_ACCEPT",state(id));assertEquals(original,Input.id(order(id).get("repairer_user_id")));repair.decision(new CurrentUser(original,"repairer","Original","REPAIRER"),id,Map.of("accept",false,"reason","已离岗"));assertEquals("PENDING_ACCEPT",state(id));assertNotEquals(original,Input.id(order(id).get("repairer_user_id")));assertEquals("AUTO",db.one("SELECT dispatch_mode FROM repair_dispatch WHERE order_id=? ORDER BY dispatch_id DESC LIMIT 1",id).get("dispatch_mode"));assertEquals(1L,db.count("SELECT COUNT(*) FROM repair_dispatch WHERE order_id=? AND repairer_user_id=? AND dispatch_status='REJECTED'",id,original));}
 @Test void adminCanRemindManagerAboutUnescalatedReviewsAndManagerCanRemindPendingAccept(){long reviewOrder=create();repair.remindManagerReview(admin,reviewOrder);assertTrue(notice.list(manager,Map.of()).stream().anyMatch(item->String.valueOf(item.get("title")).contains("请宿管审核报修工单")&&String.valueOf(item.get("content")).contains(String.valueOf(order(reviewOrder).get("order_no")))));assertThrows(BizException.class,()->repair.remindManagerReview(manager,reviewOrder));long assigned=create();repair.review(manager,assigned,Map.of("pass",true,"urgent",true));long repairerId=Input.id(order(assigned).get("repairer_user_id"));repair.remindAccept(manager,assigned);assertTrue(notice.list(new CurrentUser(repairerId,"repairer","Repairer","REPAIRER"),Map.of()).stream().anyMatch(item->String.valueOf(item.get("title")).contains("请确认维修派单")&&String.valueOf(item.get("content")).contains(String.valueOf(order(assigned).get("order_no")))));}
 @Test void expiredOriginalRepairDeadlineKeepsOverdueDelayReviewInAuditQueueAndMayBeApproved()throws Exception{
  long id=accepted();repair.delay(worker,id,Map.of("reason","Parts","requestedMinutes",180,"fileIds",List.of(photo(worker))));
  db.update("UPDATE repair_delay_request SET created_at=DATE_SUB(NOW(),INTERVAL 3 DAY) WHERE order_id=?",id);db.update("UPDATE repair_dispatch SET repair_deadline=DATE_SUB(NOW(),INTERVAL 1 MINUTE) WHERE order_id=?",id);repair.tick();
  assertEquals("DELAYED",state(id));assertEquals(0L,Input.id(order(id).get("repair_timeout_count")));
  var overdue=repair.list(manager,Map.of("status","AUDIT_OVERDUE"),false).stream().filter(row->Input.id(row.get("order_id"))==id).findFirst().orElseThrow();
  assertTrue(Input.flag(overdue,"delay_pending"));assertTrue(Input.flag(overdue,"review_overdue"));assertTrue(Input.flag(overdue,"delay_approval_allowed"));
  assertTrue(repair.list(manager,Map.of("status","IN_REPAIR"),false).stream().anyMatch(row->Input.id(row.get("order_id"))==id));
  repair.reviewDelay(admin,id,Map.of("pass",true));assertThrows(BizException.class,()->repair.reviewDelay(manager,id,Map.of("pass",true)));
  assertEquals("DELAYED",state(id));assertEquals("APPROVED",db.one("SELECT current_status FROM repair_delay_request WHERE order_id=?",id).get("current_status"));
 }
  @Test void overdueDelayRemainsVisibleAndAdminCanReviewIt()throws Exception{long id=accepted();repair.delay(worker,id,Map.of("reason","Parts","requestedMinutes",180,"fileIds",List.of(photo(worker))));db.update("UPDATE repair_delay_request SET created_at=DATE_SUB(NOW(),INTERVAL 3 DAY) WHERE order_id=?",id);repair.tick();assertEquals("DELAYED",state(id));var managerRows=repair.list(manager,Map.of("status","DELAY_PENDING"),false);var delay=managerRows.stream().filter(row->Input.id(row.get("order_id"))==id).findFirst().orElseThrow();assertTrue(Input.flag(delay,"delay_pending"));var adminRows=repair.list(admin,Map.of("status","DELAY_PENDING"),false);assertTrue(adminRows.stream().anyMatch(row->Input.id(row.get("order_id"))==id));repair.reviewDelay(admin,id,Map.of("pass",false,"reason","延期申请未获批准，维修继续跟进"));assertEquals("ACCEPTED",state(id));assertEquals("REJECTED",db.one("SELECT current_status FROM repair_delay_request WHERE order_id=?",id).get("current_status"));}
  @Test void confirmingRepairDoesNotCreateScoreLedgerEntries()throws Exception{
  long completedOrder=accepted();complete(completedOrder);long scoreEntriesBefore=db.count("SELECT COUNT(*) FROM repair_service_score_entry");repair.confirm(student,completedOrder);
  assertEquals(scoreEntriesBefore,db.count("SELECT COUNT(*) FROM repair_service_score_entry"));
 }
 @Test void equallyIdleWorkersAlternateAfterCompletion() throws Exception {
  isolateDispatchQueue();
  long alternate=management.saveUser(admin,null,Map.of("account","rotate-"+UUID.randomUUID(),"employeeNo",employeeNo("RP"),"password","123456","realName","Alternate","roleCode","REPAIRER"));
  for(long workerId:List.of(worker.id(),alternate))
   management.worker(admin,workerId,Map.of("onDuty",true,"maxActiveOrders",1,"workTypeIds",List.of(2),"buildingIds",List.of(1)));
  long first=create();
  repair.review(manager,first,Map.of("pass",true));
  long firstWorker=Input.id(order(first).get("repairer_user_id"));
  var recipient=new CurrentUser(firstWorker,"repairer","First","REPAIRER");
  repair.decision(recipient,first,Map.of("accept",true));
  repair.result(recipient,first,Map.of("result","Completed","fileIds",List.of(photo(recipient))));
  long second=create();
  repair.review(manager,second,Map.of("pass",true));
  assertEquals(firstWorker==worker.id()?alternate:worker.id(),Input.id(order(second).get("repairer_user_id")));
 }
 @Test void withdrawnReworkCanReusePhotosWithoutMixingRounds() throws Exception {
  long order=accepted();
  complete(order);
  long photoId=photo(student);
  long first=Input.id(repair.rework(student,order,Map.of("reason","Leak","fileIds",List.of(photoId))).get("requestId"));
  repair.withdrawRework(student,order,first);
  assertEquals("REPAIRED",state(order));
  long second=Input.id(repair.rework(student,order,Map.of("reason","Leak at valve","fileIds",List.of(photoId))).get("requestId"));
  assertThrows(BizException.class,()->repair.review(manager,order,Map.of("pass",true,"requestId",first)));
  repair.review(manager,order,Map.of("pass",true,"requestId",second,"repairerUserId",worker.id()));
  repair.decision(worker,order,Map.of("accept",true));
  complete(order);
  repair.confirm(student,order,Map.of("score",4,"comment","Fixed"));
  var detail=repair.detail(student,order);
  var groups=((List<?>)detail.get("files")).stream().map(f->((Map<?,?>)f).get("groupLabel")).toList();
  assertTrue(groups.containsAll(List.of("首次完工现场","第 1 次重修完工现场","第 1 次重申问题现场","第 2 次重申问题现场")));
  var rounds=json.valueToTree(detail.get("rounds"));
  assertEquals(2,rounds.size());
  var secondRound=rounds.get(1).path("sections");
  assertEquals(2,secondRound.path("申请记录").size());
  assertTrue(secondRound.path("申请记录").get(0).path("title").asText().contains("撤回"));
  assertTrue(secondRound.path("申请记录").get(1).path("title").asText().contains("审核通过"));
  for(var round:rounds){
   assertEquals(1,round.path("sections").path("维修结果").size());
   assertEquals(1,round.path("sections").path("派单记录").size());
  }
  assertEquals(4,Input.id(detail.get("score")));
  assertNotNull(detail.get("confirmed_at"));
  var workerDetail=repair.detail(worker,order);
  assertFalse(workerDetail.containsKey("score"));
  assertFalse(workerDetail.containsKey("comment"));
 }
 @Test void reworkReusesOriginalOrderAndPreservesRepairHistory()throws Exception{long id=create(),building=Input.id(order(id).get("building_id")),managerId=Input.id(db.one("SELECT manager_user_id FROM manager_building_scope WHERE building_id=? ORDER BY manager_user_id LIMIT 1",building).get("manager_user_id"));var scopedManager=new CurrentUser(managerId,"manager","Manager","DORM_MANAGER");repair.review(scopedManager,id,Map.of("pass",true));assertEquals("PENDING_ACCEPT",state(id));long workerId=Input.id(order(id).get("repairer_user_id"));var scopedWorker=new CurrentUser(workerId,"repairer","Repairer","REPAIRER");repair.decision(scopedWorker,id,Map.of("accept",true));repair.result(scopedWorker,id,Map.of("result","First repair","fileIds",List.of(photo(scopedWorker))));assertEquals(id,Input.id(repair.rework(student,id,Map.of("reason","Still broken")).get("orderId")));assertEquals(1L,db.count("SELECT COUNT(*) FROM repair_rework_request WHERE order_id=? AND reason='Still broken' AND request_status='PENDING'",id));assertEquals("PENDING_REVIEW",state(id));repair.review(scopedManager,id,Map.of("pass",true));assertEquals("PENDING_ACCEPT",state(id));workerId=Input.id(order(id).get("repairer_user_id"));scopedWorker=new CurrentUser(workerId,"repairer","Repairer","REPAIRER");repair.decision(scopedWorker,id,Map.of("accept",true));repair.result(scopedWorker,id,Map.of("result","Second repair","fileIds",List.of(photo(scopedWorker))));assertEquals(2L,db.count("SELECT COUNT(*) FROM repair_result WHERE order_id=?",id));assertEquals(2,((List<?>)repair.detail(student,id).get("resultHistory")).size());repair.confirm(student,id);assertEquals("ARCHIVED",state(id));}
 @Test void emergencyCallEditsOnlyTheExistingRecordInItsOrder(){
  long order=create(),other=create();
  var original=Map.<String,Object>of("receivedAt","2025-01-01T09:30","responder","值班宿管","situation","已联系维修人员");
  repair.emergencyCall(manager,order,null,original);
  var call=((List<Map<String,Object>>)repair.detail(manager,order).get("emergencyCalls")).get(0);
  long callId=Input.id(call.get("call_id"));
  var corrected=Map.<String,Object>of("receivedAt","2025-01-01T09:20","responder","陈老师","situation","已到场检查");
  assertThrows(BizException.class,()->repair.emergencyCall(student,order,callId,corrected));
  assertThrows(BizException.class,()->repair.emergencyCall(admin,other,callId,corrected));
  repair.emergencyCall(admin,order,callId,corrected);
  var calls=(List<Map<String,Object>>)repair.detail(manager,order).get("emergencyCalls");
  assertEquals(1,calls.size());
  assertEquals(call.get("recorded_at"),calls.get(0).get("recorded_at"));
  assertEquals(Input.time(corrected.get("receivedAt")),Input.time(calls.get(0).get("received_at")));
  assertEquals("陈老师",calls.get(0).get("responder"));
  assertEquals("已到场检查",calls.get(0).get("situation"));
 }
 @Test void timersAreIdempotent()throws Exception{long waiting=create();repair.review(manager,waiting,Map.of("pass",true));db.update("UPDATE repair_dispatch SET accept_deadline=DATE_SUB(NOW(),INTERVAL 1 MINUTE) WHERE order_id=?",waiting);long repaired=accepted();complete(repaired);db.update("UPDATE repair_result SET created_at=DATE_SUB(NOW(),INTERVAL 8 DAY) WHERE order_id=?",repaired);long edit=create();repair.review(manager,edit,Map.of("pass",false,"reason","Clarify"));db.update("UPDATE repair_audit SET created_at=DATE_SUB(NOW(),INTERVAL 8 DAY) WHERE order_id=?",edit);repair.tick();repair.tick();assertEquals(1L,Input.id(order(waiting).get("accept_timeout_count")));assertEquals("ARCHIVED",state(repaired));assertEquals("CLOSED",state(edit));assertEquals(1L,db.count("SELECT COUNT(*) FROM repair_confirmation WHERE order_id=?",repaired));}
 @Test void stayLocksResubmitsAndArchives(){long b=batch();publish(b);long a=application(b);assertFalse(stay.list(manager).stream().anyMatch(x->Input.id(x.get("application_id"))==a));stay.submit(student,a);assertThrows(BizException.class,()->stay.review(manager,a,Map.of("pass",true)));stay.lock(manager,a,true);assertThrows(BizException.class,()->stay.save(student,stayBody(b)));stay.review(manager,a,Map.of("pass",false,"reason","Need details","resubmitDeadline",LocalDateTime.now().plusHours(2).toString()));application(b);assertEquals("PENDING_EDIT",stayState(a));stay.submit(student,a);assertEquals("UNDER_REVIEW",stayState(a));assertThrows(BizException.class,()->stay.review(manager,a,Map.of("pass",true)));db.update("UPDATE stay_application SET resubmit_deadline=DATE_SUB(NOW(),INTERVAL 1 MINUTE) WHERE application_id=?",a);stay.review(manager,a,Map.of("pass",true));db.update("UPDATE stay_date_range d JOIN stay_version v ON v.version_id=d.version_id SET d.start_date=DATE_SUB(CURRENT_DATE(),INTERVAL 2 DAY),d.end_date=DATE_SUB(CURRENT_DATE(),INTERVAL 1 DAY) WHERE v.application_id=?",a);stay.tick();assertEquals("COMPLETED",stayState(a));}
 @Test void staySharedBoundaryIsOverlap(){LocalDate d=LocalDate.now();assertThrows(BizException.class,()->StayService.validateRanges(List.of(Map.of("startDate",d.toString(),"endDate",d.plusDays(2).toString()),Map.of("startDate",d.plusDays(2).toString(),"endDate",d.plusDays(3).toString())),d,d.plusDays(5)));}
 @Test void unsubmittedEditsAreNotReviewed(){long b=batch();publish(b);long a=application(b);stay.submit(student,a);var edit=new HashMap<>(stayBody(b));edit.put("reason","Unsubmitted draft");stay.save(student,edit);assertEquals("Study",stay.list(manager).stream().filter(x->Input.id(x.get("application_id"))==a).findFirst().orElseThrow().get("reason"));stay.lock(manager,a,true);stay.review(manager,a,Map.of("pass",true));assertEquals("Study",stay.list(student).stream().filter(x->Input.id(x.get("application_id"))==a).findFirst().orElseThrow().get("reason"));}
 @Test void stayAutomaticLockAndExpiredReturn(){long b=batch();publish(b);long a=application(b);stay.submit(student,a);db.update("UPDATE stay_building_rule SET application_deadline=DATE_SUB(NOW(),INTERVAL 1 MINUTE) WHERE batch_id=?",b);stay.tick();assertEquals("UNDER_REVIEW",stayState(a));assertThrows(BizException.class,()->stay.lock(manager,a,false));stay.review(manager,a,Map.of("pass",false,"reason","Incomplete","resubmitDeadline",LocalDateTime.now().plusHours(1).toString()));db.update("UPDATE stay_application SET resubmit_deadline=DATE_SUB(NOW(),INTERVAL 1 MINUTE) WHERE application_id=?",a);stay.tick();assertEquals("ARCHIVED",stayState(a));assertEquals("未按期重新提交",db.one("SELECT archive_reason FROM stay_application WHERE application_id=?",a).get("archive_reason"));}
  @Test void studentAndBuildingIsolation(){long id=create();long other=management.saveUser(admin,null,Map.of("account","other","studentNo",studentNo(),"realName","Other","gender","OTHER","roleCode","STUDENT","password","123456"));var user=new CurrentUser(other,"other","Other","STUDENT");assertEquals(403,assertThrows(BizException.class,()->repair.detail(user,id)).status());long mgr=management.saveUser(admin,null,Map.of("account","othermanager","employeeNo",employeeNo("DM"),"realName","Other","roleCode","DORM_MANAGER","password","123456"));management.managerScope(admin,mgr,Map.of("buildingId",2));var m=new CurrentUser(mgr,"othermanager","Other","DORM_MANAGER");assertTrue(repair.list(m).isEmpty());assertEquals(403,assertThrows(BizException.class,()->repair.review(m,id,Map.of("pass",true))).status());assertEquals(403,assertThrows(BizException.class,()->files.get(user,photo(student))).status());}
 @Test void loginLogoutAndHttpStatus()throws Exception{String login=mvc.perform(post("/api/v1/auth/login").contentType("application/json").content("{\"loginAccount\":\"student1\",\"password\":\"123456\"}")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();String token=json.readTree(login).path("data").path("token").asText();mvc.perform(get("/api/v1/admin/users").header("Authorization","Bearer "+token)).andExpect(status().isForbidden());mvc.perform(post("/api/v1/auth/logout").header("Authorization","Bearer "+token)).andExpect(status().isOk());mvc.perform(get("/api/v1/auth/me").header("Authorization","Bearer "+token)).andExpect(status().isUnauthorized());mvc.perform(post("/api/v1/auth/login").contentType("application/json").content("{}")).andExpect(status().isBadRequest());}
 @Test void occupiedBedAndUnauthorizedMessageAreRejected(){long other=management.saveUser(admin,null,Map.of("account","newstudent","studentNo",studentNo(),"realName","New","gender","OTHER","roleCode","STUDENT","password","123456"));assertThrows(BizException.class,()->management.assign(admin,Map.of("studentId",other,"bedId",1)));notice.send(List.of(3L),"Private","Repair only");long id=db.count("SELECT MAX(message_id) FROM site_message");assertEquals(403,assertThrows(BizException.class,()->notice.read(student,id)).status());}
}
