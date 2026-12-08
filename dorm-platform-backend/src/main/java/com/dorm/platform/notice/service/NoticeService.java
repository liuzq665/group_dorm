package com.dorm.platform.notice.service;

import com.dorm.platform.common.*;
import com.dorm.platform.security.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;
import static com.dorm.platform.common.Input.*;

@Service
public class NoticeService {
 private final SqlStore db;
 private final DataScope scope;
 private final NotificationDeliveryService externalDelivery;

 public NoticeService(SqlStore db,DataScope scope,NotificationDeliveryService externalDelivery){this.db=db;this.scope=scope;this.externalDelivery=externalDelivery;}

 @Transactional public void send(Collection<Long> users,String title,String content){
  if(users.isEmpty())return;
  long message=db.insert("INSERT INTO site_message(target_role,title,content,delivered_at) VALUES('DIRECT',?,?,NOW())",title,content);
  for(long user:new HashSet<>(users)){
   db.update("INSERT IGNORE INTO message_target(message_id,user_id) VALUES(?,?)",message,user);
   db.update("INSERT IGNORE INTO message_receipt(message_id,user_id) VALUES(?,?)",message,user);
  }
  externalDelivery.enqueue(message,users);
 }

 @Transactional public void sendFrom(CurrentUser publisher,Collection<Long> users,String title,String content){
  if(users.isEmpty())return;
  long message=db.insert("INSERT INTO site_message(target_role,title,content,publisher_user_id,delivered_at) VALUES('DIRECT',?,?,?,NOW())",title,content,publisher.id());
  for(long user:new HashSet<>(users)){
   db.update("INSERT IGNORE INTO message_target(message_id,user_id) VALUES(?,?)",message,user);
   db.update("INSERT IGNORE INTO message_receipt(message_id,user_id) VALUES(?,?)",message,user);
  }
  externalDelivery.enqueue(message,users);
 }

 @Transactional public void sendFrom(CurrentUser publisher,Collection<Long> users,String title,String content,Collection<Long> buildings,Collection<Long> attachments){
  title=content.replaceFirst("[\\u5df2\\uFF1B].*$","");
  if(users.isEmpty())return;
  BizException.require(db.count("SELECT COUNT(*) FROM site_message m WHERE m.publisher_user_id=? AND m.title=? AND m.content=? AND m.delivered_at IS NOT NULL",publisher.id(),title,content)==0,"该版本消息已经发布过");
  long message=db.insert("INSERT INTO site_message(target_role,title,content,publisher_user_id,delivered_at) VALUES('DIRECT',?,?,?,NOW())",title,content,publisher.id());
  for(long building:new LinkedHashSet<>(buildings))db.update("INSERT IGNORE INTO message_building_target(message_id,building_id) VALUES(?,?)",message,building);
  for(long file:new LinkedHashSet<>(attachments))db.update("INSERT IGNORE INTO message_attachment(message_id,file_id) VALUES(?,?)",message,file);
  for(long user:new HashSet<>(users)){
   db.update("INSERT IGNORE INTO message_target(message_id,user_id) VALUES(?,?)",message,user);
   db.update("INSERT IGNORE INTO message_receipt(message_id,user_id) VALUES(?,?)",message,user);
  }
  externalDelivery.enqueue(message,users);
 }

 public void admins(String title,String content){
  send(db.rows("SELECT user_id FROM v_user_identity WHERE role_code='ADMIN' AND enabled=1").stream().map(x->id(x.get("user_id"))).toList(),title,content);
 }

 public void admins(long building,String title,String content){
  var admins=db.rows("SELECT user_id FROM v_user_identity WHERE role_code='ADMIN' AND enabled=1").stream().map(x->id(x.get("user_id"))).toList();
  if(admins.isEmpty())return;
  long message=db.insert("INSERT INTO site_message(target_role,title,content,delivered_at) VALUES('DIRECT',?,?,NOW())",title,content);
  db.update("INSERT INTO message_building_target(message_id,building_id) VALUES(?,?)",message,building);
  for(long user:new HashSet<>(admins)){
   db.update("INSERT IGNORE INTO message_target(message_id,user_id) VALUES(?,?)",message,user);
   db.update("INSERT IGNORE INTO message_receipt(message_id,user_id) VALUES(?,?)",message,user);
  }
  externalDelivery.enqueue(message,admins);
 }

 public void managers(long building,String title,String content){
  var managers=db.rows("SELECT manager_user_id user_id FROM manager_building_scope WHERE building_id=?",building).stream().map(x->id(x.get("user_id"))).toList();
  if(managers.isEmpty())return;
  long message=db.insert("INSERT INTO site_message(target_role,title,content,delivered_at) VALUES('DIRECT',?,?,NOW())",title,content);
  db.update("INSERT INTO message_building_target(message_id,building_id) VALUES(?,?)",message,building);
  for(long user:new HashSet<>(managers)){
   db.update("INSERT IGNORE INTO message_target(message_id,user_id) VALUES(?,?)",message,user);
   db.update("INSERT IGNORE INTO message_receipt(message_id,user_id) VALUES(?,?)",message,user);
  }
  externalDelivery.enqueue(message,managers);
 }

 public long unreadCount(CurrentUser u){return u.role().equals("ADMIN")?db.count("SELECT COUNT(*) FROM message_receipt r JOIN site_message m ON m.message_id=r.message_id WHERE r.user_id=? AND r.read_at IS NULL AND m.publisher_user_id IS NULL AND EXISTS(SELECT 1 FROM message_target t JOIN v_user_identity i ON i.user_id=t.user_id WHERE t.message_id=m.message_id AND i.role_code='ADMIN')",u.id()):db.count("SELECT COUNT(*) FROM message_receipt WHERE user_id=? AND read_at IS NULL",u.id());}

 public List<Map<String,Object>> list(CurrentUser u,Map<String,String> filters){
  boolean admin=u.role().equals("ADMIN");
  String readLabel=admin?"IF(p.role_code='DORM_MANAGER' OR m.publisher_user_id IS NOT NULL,'已读',IF(r.message_id IS NULL,'已读',IF(r.read_at IS NULL,'未读','已读')))":"IF(r.message_id IS NULL,'发送给他人',IF(r.read_at IS NULL,'未读','已读'))";
  StringBuilder sql=new StringBuilder("SELECT m.message_id,m.title,m.content,m.created_at,m.delivered_at,r.read_at,"+readLabel+" read_label,IF(r.message_id IS NULL,0,1) is_recipient,m.publisher_user_id,COALESCE(p.real_name,'系统') publisher_name,p.role_code publisher_role,CASE WHEN m.publisher_user_id=? THEN '我发布的' WHEN p.role_code='DORM_MANAGER' THEN '宿管发布' WHEN p.role_code='ADMIN' THEN '系统管理员发布' WHEN m.publisher_user_id IS NULL AND EXISTS(SELECT 1 FROM message_target smt JOIN v_user_identity su ON su.user_id=smt.user_id WHERE smt.message_id=m.message_id AND su.role_code='ADMIN') THEN '系统通知' ELSE '系统通知' END source_label,(SELECT GROUP_CONCAT(DISTINCT CASE i.role_code WHEN 'STUDENT' THEN '学生' WHEN 'DORM_MANAGER' THEN '宿管' WHEN 'REPAIRER' THEN '维修人员' WHEN 'ADMIN' THEN '系统管理员' END ORDER BY i.role_code SEPARATOR '、') FROM message_target mt2 JOIN v_user_identity i ON i.user_id=mt2.user_id WHERE mt2.message_id=m.message_id) recipient_roles");
  sql.append(" FROM site_message m ");
  if(admin)sql.append("LEFT JOIN message_receipt r ON r.message_id=m.message_id AND r.user_id=? LEFT JOIN v_user_identity p ON p.user_id=m.publisher_user_id");
  else sql.append("LEFT JOIN message_receipt r ON r.message_id=m.message_id AND r.user_id=? LEFT JOIN v_user_identity p ON p.user_id=m.publisher_user_id");
  if(admin)sql.append(" WHERE (p.role_code='DORM_MANAGER' OR m.publisher_user_id=? OR (m.publisher_user_id IS NULL AND EXISTS(SELECT 1 FROM message_target smt JOIN v_user_identity su ON su.user_id=smt.user_id WHERE smt.message_id=m.message_id AND su.role_code='ADMIN'))) AND (r.deleted_at IS NULL OR (m.publisher_user_id=? AND m.delivered_at IS NULL))");
  else sql.append(" WHERE ((m.delivered_at IS NOT NULL AND r.message_id IS NOT NULL) OR m.publisher_user_id=?) AND (r.deleted_at IS NULL OR (m.publisher_user_id=? AND m.delivered_at IS NULL))");
  List<Object> args=new ArrayList<>();args.add(u.id());args.add(u.id());args.add(u.id());args.add(u.id());
  String sender=Objects.toString(filters.get("sender"),"").trim();
  String read=Objects.toString(filters.get("read"),"").trim();
  if(!(admin&&Set.of("DORM_MANAGER","MINE").contains(sender))){
   if(read.equals("read"))sql.append(" AND (r.read_at IS NOT NULL OR (m.publisher_user_id IS NOT NULL AND "+(admin?"1=1":"1=0")+"))");
   else if(read.equals("unread")){sql.append(" AND r.message_id IS NOT NULL AND r.read_at IS NULL");if(admin)sql.append(" AND m.publisher_user_id IS NULL AND EXISTS(SELECT 1 FROM message_target smt JOIN v_user_identity su ON su.user_id=smt.user_id WHERE smt.message_id=m.message_id AND su.role_code='ADMIN')");}
  }
  String from=Objects.toString(filters.get("from"),"").trim(),to=Objects.toString(filters.get("to"),"").trim();
  if(!from.isEmpty()){sql.append(" AND m.created_at>=?");args.add(from+" 00:00:00");}
  if(!to.isEmpty()){sql.append(" AND m.created_at<DATE_ADD(?,INTERVAL 1 DAY)");args.add(to);}
  if(admin){
   if(sender.equals("SYSTEM"))sql.append(" AND m.publisher_user_id IS NULL AND EXISTS(SELECT 1 FROM message_target smt JOIN v_user_identity su ON su.user_id=smt.user_id WHERE smt.message_id=m.message_id AND su.role_code='ADMIN')");
   else if(sender.equals("DORM_MANAGER"))sql.append(" AND p.role_code='DORM_MANAGER'");
   else if(sender.equals("MINE")){sql.append(" AND m.publisher_user_id=?");args.add(u.id());}
   String publisher=Objects.toString(filters.get("publisher"),"").trim();if(!publisher.isEmpty()){sql.append(" AND p.real_name LIKE ?");args.add("%"+publisher+"%");}
   String building=Objects.toString(filters.get("building"),"").trim();
   if(!building.isEmpty()){
    sql.append(" AND (EXISTS(SELECT 1 FROM message_building_target x WHERE x.message_id=m.message_id AND x.building_id=?) OR m.target_role=CONCAT('BUILDING:',?) OR EXISTS(SELECT 1 FROM message_target x JOIN v_accommodation_current h ON h.student_id=x.user_id WHERE x.message_id=m.message_id AND h.building_id=?) OR EXISTS(SELECT 1 FROM repair_order ro JOIN dorm_room rr ON rr.room_id=ro.room_id WHERE m.content LIKE CONCAT('%',ro.order_no,'%') AND rr.building_id=?))");
    args.add(id(building));args.add(building);args.add(id(building));args.add(id(building));
   }
  }else if(sender.equals("SYSTEM"))sql.append(" AND m.publisher_user_id IS NULL");
  else if(sender.equals("ADMIN"))sql.append(" AND p.role_code='ADMIN'");
  else if(sender.equals("DORM_MANAGER"))sql.append(" AND p.role_code='DORM_MANAGER'");
  else if(sender.equals("MINE")){sql.append(" AND m.publisher_user_id=?");args.add(u.id());
  }
  sql.append(" ORDER BY m.message_id DESC LIMIT 500");
  List<Map<String,Object>> rows=db.rows(sql.toString(),args.toArray());
  enrichListRows(rows);
  return rows;
 }

 private void enrichListRows(List<Map<String,Object>> rows){
  if(rows.isEmpty())return;
  List<Long> messageIds=rows.stream().map(row->id(row.get("message_id"))).toList();
  String placeholders=String.join(",",Collections.nCopies(messageIds.size(),"?"));
  Object[] ids=messageIds.toArray();
  Map<Long,List<Map<String,Object>>> attachmentsByMessage=new HashMap<>();
  for(var file:db.rows("SELECT a.message_id,f.file_id,f.original_name,f.content_type,f.size_bytes FROM message_attachment a JOIN file_resource f ON f.file_id=a.file_id WHERE a.message_id IN ("+placeholders+") ORDER BY a.message_id,f.original_name",ids))attachmentsByMessage.computeIfAbsent(id(file.get("message_id")),key->new ArrayList<>()).add(file);

  Map<Long,String> buildingsByMessage=new HashMap<>();
  Map<Long,Long> buildingCountByMessage=new HashMap<>();
  for(var row:db.rows("SELECT t.message_id,COUNT(DISTINCT t.building_id) building_count,GROUP_CONCAT(DISTINCT b.building_name ORDER BY b.building_name SEPARATOR '|') building_names FROM message_building_target t JOIN building b ON b.building_id=t.building_id WHERE t.message_id IN ("+placeholders+") GROUP BY t.message_id",ids)){
   long messageId=id(row.get("message_id"));buildingsByMessage.put(messageId,Objects.toString(row.get("building_names"),""));buildingCountByMessage.put(messageId,id(row.get("building_count")));
  }
  String recipientBuildingSql="SELECT scoped.message_id,COUNT(DISTINCT scoped.building_id) building_count,GROUP_CONCAT(DISTINCT b.building_name ORDER BY b.building_name SEPARATOR '|') building_names FROM ("
   +"SELECT mt.message_id,ac.building_id FROM message_target mt JOIN v_accommodation_current ac ON ac.student_id=mt.user_id WHERE mt.message_id IN ("+placeholders+") "
   +"UNION SELECT mt.message_id,s.building_id FROM message_target mt JOIN manager_building_scope s ON s.manager_user_id=mt.user_id WHERE mt.message_id IN ("+placeholders+") "
   +"UNION SELECT mt.message_id,s.building_id FROM message_target mt JOIN repairer_building_scope s ON s.repairer_user_id=mt.user_id WHERE mt.message_id IN ("+placeholders+") "
   +"UNION SELECT m.message_id,r.building_id FROM site_message m JOIN repair_order o ON m.content LIKE CONCAT('%',o.order_no,'%') JOIN dorm_room r ON r.room_id=o.room_id WHERE m.publisher_user_id IS NULL AND m.message_id IN ("+placeholders+")"
   +") scoped JOIN building b ON b.building_id=scoped.building_id GROUP BY scoped.message_id";
  List<Object> scopeArgs=new ArrayList<>();for(int i=0;i<4;i++)scopeArgs.addAll(messageIds);
  for(var row:db.rows(recipientBuildingSql,scopeArgs.toArray())){long messageId=id(row.get("message_id"));if(buildingCountByMessage.containsKey(messageId))continue;buildingsByMessage.put(messageId,Objects.toString(row.get("building_names"),""));buildingCountByMessage.put(messageId,id(row.get("building_count")));}

  long totalBuildings=db.count("SELECT COUNT(*) FROM building");
  for(var row:rows){
   long messageId=id(row.get("message_id"));var attachments=attachmentsByMessage.getOrDefault(messageId,List.of());
   row.put("attachments",attachments);row.put("attachment_names",attachments.isEmpty()?"-":String.join("、",attachments.stream().map(file->Objects.toString(file.get("original_name"),"")).toList()));
   String names=buildingsByMessage.get(messageId);if(names==null||names.isBlank())names="未指定";else if(totalBuildings>0&&Objects.equals(buildingCountByMessage.get(messageId),totalBuildings))names="全部楼栋";else names=names.replace("|","\n");
   row.put("building_names",names);
  }
 }

 public List<Map<String,Object>> list(CurrentUser u){return list(u,Map.of());}

 public void read(CurrentUser u,long message){
  if(db.update("UPDATE message_receipt SET read_at=COALESCE(read_at,NOW()) WHERE message_id=? AND user_id=? AND deleted_at IS NULL",message,u.id())==0&&db.count("SELECT COUNT(*) FROM message_receipt WHERE message_id=? AND user_id=? AND deleted_at IS NULL",message,u.id())==0)throw BizException.forbidden();
 }

 @Transactional public void withdraw(CurrentUser u,long message){
  BizException.require(db.count("SELECT COUNT(*) FROM site_message WHERE message_id=? AND publisher_user_id=?",message,u.id())>0,"只能撤回自己发布的消息");
  db.update("UPDATE message_receipt SET deleted_at=NOW() WHERE message_id=? AND deleted_at IS NULL",message);
  db.update("UPDATE site_message SET delivered_at=NULL WHERE message_id=?",message);
  db.update("UPDATE notification_delivery SET delivery_status='SKIPPED',last_error='原消息已撤回' WHERE message_id=? AND delivery_status IN ('PENDING','FAILED')",message);
  db.log(u.id(),"notice","withdraw",message);
 }

 @Transactional public void republish(CurrentUser u,long message,String title,String content){
  BizException.require(db.count("SELECT COUNT(*) FROM site_message WHERE message_id=? AND publisher_user_id=? AND delivered_at IS NULL",message,u.id())>0,"只能编辑自己已撤回的消息");
  db.update("UPDATE site_message SET title=?,content=?,delivered_at=NOW(),publish_at=NOW() WHERE message_id=?",required(Map.of("title",title),"title"),required(Map.of("content",content),"content"),message);
  db.update("UPDATE message_receipt SET deleted_at=NULL,read_at=NULL WHERE message_id=?",message);
  db.update("UPDATE notification_delivery d JOIN user_notification_preference p ON p.user_id=d.user_id AND p.channel=d.channel AND p.enabled=1 SET d.delivery_status='PENDING',d.attempt_count=0,d.next_attempt_at=NOW(),d.last_error=NULL,d.delivered_at=NULL,d.provider_message_id=NULL WHERE d.message_id=? AND d.delivery_status IN ('SENT','FAILED','SKIPPED')",message);
  externalDelivery.enqueue(message,db.rows("SELECT user_id FROM message_target WHERE message_id=?",message).stream().map(row->id(row.get("user_id"))).toList());
  db.log(u.id(),"notice","republish",message);
 }

 @Transactional public void readSelected(CurrentUser u,List<Long> messageIds){
  List<Long> ids=messageIds.stream().distinct().toList();BizException.require(!ids.isEmpty()&&ids.size()<=500,"请选择要标为已读的消息");
  String placeholders=String.join(",",Collections.nCopies(ids.size(),"?"));List<Object> args=new ArrayList<>();args.add(u.id());args.addAll(ids);
  db.update("UPDATE message_receipt SET read_at=COALESCE(read_at,NOW()) WHERE user_id=? AND deleted_at IS NULL AND read_at IS NULL AND message_id IN ("+placeholders+")",args.toArray());
 }

 @Transactional public int deleteSelected(CurrentUser u,List<Long> messageIds){
  List<Long> ids=messageIds.stream().distinct().toList();BizException.require(!ids.isEmpty()&&ids.size()<=500,"请选择要删除的消息");
  boolean admin=u.role().equals("ADMIN");
  for(long message:ids){
   long visible=admin
    ?db.count("SELECT COUNT(*) FROM site_message m LEFT JOIN v_user_identity p ON p.user_id=m.publisher_user_id WHERE m.message_id=? AND (p.role_code='DORM_MANAGER' OR m.publisher_user_id=? OR (m.publisher_user_id IS NULL AND EXISTS(SELECT 1 FROM message_receipt r JOIN message_target t ON t.message_id=r.message_id JOIN v_user_identity i ON i.user_id=t.user_id WHERE r.message_id=m.message_id AND r.user_id=? AND i.role_code='ADMIN')))",message,u.id(),u.id())
    :db.count("SELECT COUNT(*) FROM site_message m JOIN message_receipt r ON r.message_id=m.message_id WHERE m.message_id=? AND m.delivered_at IS NOT NULL AND r.user_id=? AND r.deleted_at IS NULL",message,u.id());
   BizException.require(visible>0,"所选消息不存在或无权操作");
   db.update("INSERT INTO message_receipt(message_id,user_id,read_at,deleted_at) VALUES(?,?,NOW(),NOW()) ON DUPLICATE KEY UPDATE read_at=COALESCE(read_at,NOW()),deleted_at=NOW()",message,u.id());
   db.log(u.id(),"notice","delete",message);
  }
  return ids.size();
 }

 @Transactional public void publish(CurrentUser u,Map<String,Object>b){
  role(u,"ADMIN","DORM_MANAGER");
  String target=text(b,"targetRole");
  Set<String> allowedRoles=u.role().equals("ADMIN")?Set.of("ALL","STUDENT","DORM_MANAGER","REPAIRER","ADMIN"):Set.of("ALL","STUDENT");
  BizException.require(allowedRoles.contains(target),"消息对象无效");
  List<Long> available=(u.role().equals("ADMIN")
    ?db.rows("SELECT building_id FROM building ORDER BY building_id")
    :db.rows("SELECT building_id FROM manager_building_scope WHERE manager_user_id=? ORDER BY building_id",u.id()))
    .stream().map(x->id(x.get("building_id"))).toList();
  LinkedHashSet<Long> selected=new LinkedHashSet<>();
  Object raw=b.get("buildingIds");
  if(raw instanceof List<?> ids)for(Object value:ids)selected.add(id(value));
  else if(b.get("buildingId")!=null&&!text(b,"buildingId").isBlank())selected.add(id(b.get("buildingId")));
  if(selected.isEmpty())selected.addAll(available);
  BizException.require(!selected.isEmpty()&&available.containsAll(selected),"楼栋范围无效或无权限");
  String placeholders=String.join(",",Collections.nCopies(selected.size(),"?"));
  List<Object> buildingArgs=new ArrayList<>(selected);
  LinkedHashSet<Long> recipients=new LinkedHashSet<>();
  if(target.equals("STUDENT")||target.equals("ALL"))
   db.rows("SELECT DISTINCT student_id user_id FROM v_accommodation_current WHERE building_id IN ("+placeholders+")",buildingArgs.toArray()).forEach(x->recipients.add(id(x.get("user_id"))));
  if(target.equals("DORM_MANAGER")||target.equals("ALL"))
   db.rows("SELECT DISTINCT manager_user_id user_id FROM manager_building_scope WHERE building_id IN ("+placeholders+")",buildingArgs.toArray()).forEach(x->recipients.add(id(x.get("user_id"))));
  if(target.equals("REPAIRER")||target.equals("ALL"))
   db.rows("SELECT DISTINCT repairer_user_id user_id FROM repairer_building_scope WHERE building_id IN ("+placeholders+")",buildingArgs.toArray()).forEach(x->recipients.add(id(x.get("user_id"))));
  if(target.equals("ADMIN"))db.rows("SELECT user_id FROM v_user_identity WHERE role_code='ADMIN' AND enabled=1").forEach(x->recipients.add(id(x.get("user_id"))));
  BizException.require(!recipients.isEmpty(),"所选范围没有可接收通知的账号");
  LocalDateTime at=text(b,"publishAt").isBlank()?LocalDateTime.now().withNano(0):time(b.get("publishAt"));
  long message=db.insert("INSERT INTO site_message(target_role,title,content,publisher_user_id,publish_at) VALUES('BUILDINGS',?,?,?,?)",required(b,"title"),required(b,"content"),u.id(),at);
  for(long building:selected)db.update("INSERT INTO message_building_target(message_id,building_id) VALUES(?,?)",message,building);
  for(long user:recipients)db.update("INSERT INTO message_target(message_id,user_id) VALUES(?,?)",message,user);
  Object filesRaw=b.get("attachmentIds");
  List<?> attachmentIds=filesRaw instanceof List<?> files?files:List.of();
  BizException.require(attachmentIds.size()<=8,"最多添加8个附件");
  for(Object value:attachmentIds){long file=id(value);boolean own=db.count("SELECT COUNT(*) FROM file_resource WHERE file_id=? AND uploader_user_id=?",file,u.id())>0;
   boolean batchMaterial=u.role().equals("DORM_MANAGER")&&db.count("SELECT COUNT(*) FROM stay_batch_material m JOIN stay_batch b ON b.batch_id=m.batch_id WHERE m.file_id=? AND b.current_status='OPEN' AND EXISTS(SELECT 1 FROM manager_building_scope WHERE manager_user_id=?)",file,u.id())>0;
   if(!own&&!batchMaterial)throw BizException.forbidden();db.update("INSERT INTO message_attachment(message_id,file_id) VALUES(?,?)",message,file);}
  deliver();
  if(b.get("stayBatchId")!=null){
   role(u,"ADMIN");long batchId=id(b.get("stayBatchId"));
   var batch=db.one("SELECT current_status FROM stay_batch WHERE batch_id=? FOR UPDATE",batchId);
   BizException.require(Set.of("DRAFT","OPEN").contains(batch.get("current_status")),"当前批次不能发布留宿通知");
   db.update("UPDATE stay_batch SET current_status='OPEN' WHERE batch_id=?",batchId);
   db.log(u.id(),"stay","publish_schoolwide",batchId);
  }
  db.log(u.id(),"notice","publish",message);
 }

 @Transactional public void deliver(){
  for(var message:db.rows("SELECT message_id FROM site_message WHERE delivered_at IS NULL AND publish_at<=NOW() FOR UPDATE")){
   long messageId=id(message.get("message_id"));
   db.update("INSERT IGNORE INTO message_receipt(message_id,user_id,read_at) SELECT mt.message_id,mt.user_id,IF(i.role_code='ADMIN' AND m.publisher_user_id IS NOT NULL,NOW(),NULL) FROM message_target mt JOIN v_user_identity i ON i.user_id=mt.user_id JOIN site_message m ON m.message_id=mt.message_id WHERE mt.message_id=?",messageId);
   db.update("UPDATE site_message SET delivered_at=NOW() WHERE message_id=?",message.get("message_id"));
   externalDelivery.enqueue(messageId,db.rows("SELECT user_id FROM message_target WHERE message_id=?",messageId).stream().map(row->id(row.get("user_id"))).toList());
  }
 }
}
