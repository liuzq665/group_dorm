-- 至善一号楼的业务演练数据：使用真实业务描述，不参与生产派单规则配置。
SET @building_id=(SELECT building_id FROM building WHERE building_id=11 LIMIT 1);
SET @rule_id=(SELECT rule_id FROM repair_rule ORDER BY rule_id DESC LIMIT 1);
SET @worker_id=(SELECT repairer_user_id FROM repairer_profile WHERE repairer_user_id=29 AND enabled=1 LIMIT 1);

INSERT IGNORE INTO repair_order(order_no,student_id,room_id,category_id,title,description,current_status,urgent,abnormal,reject_reason,rule_id,assignment_queued_at,manual_since)
SELECT 'WX202611250101',216,a.room_id,1,'卫生间水龙头持续漏水','水龙头关闭后仍有持续滴水，地面容易积水。','PENDING_REVIEW',0,0,NULL,@rule_id,NULL,NULL
FROM v_accommodation_current a WHERE a.student_id=216 AND a.building_id=@building_id;
INSERT IGNORE INTO repair_submission_version(order_id,title,description,category_id,submitted_at)
SELECT o.order_id,o.title,o.description,o.category_id,NOW() FROM repair_order o WHERE o.order_no='WX202611250101' AND NOT EXISTS(SELECT 1 FROM repair_submission_version v WHERE v.order_id=o.order_id AND v.submitted_at IS NOT NULL);

INSERT IGNORE INTO repair_order(order_no,student_id,room_id,category_id,title,description,current_status,urgent,abnormal,reject_reason,rule_id,assignment_queued_at,manual_since)
SELECT 'WX202611250102',217,a.room_id,2,'宿舍插座接触不良','书桌旁插座偶尔断电，插头需要反复调整才能使用。','PENDING_REVIEW',1,0,NULL,@rule_id,NULL,NULL
FROM v_accommodation_current a WHERE a.student_id=217 AND a.building_id=@building_id;
INSERT IGNORE INTO repair_submission_version(order_id,title,description,category_id,submitted_at)
SELECT o.order_id,o.title,o.description,o.category_id,NOW() FROM repair_order o WHERE o.order_no='WX202611250102' AND NOT EXISTS(SELECT 1 FROM repair_submission_version v WHERE v.order_id=o.order_id AND v.submitted_at IS NOT NULL);

INSERT IGNORE INTO repair_order(order_no,student_id,room_id,category_id,title,description,current_status,urgent,abnormal,reject_reason,rule_id,assignment_queued_at,manual_since)
SELECT 'WX202611250103',218,a.room_id,2,'书桌插座无法通电','插座面板完整，但接入台灯后没有电。','PENDING_ASSIGN',0,0,NULL,@rule_id,NOW(),NULL
FROM v_accommodation_current a WHERE a.student_id=218 AND a.building_id=@building_id;
INSERT IGNORE INTO repair_submission_version(order_id,title,description,category_id,submitted_at)
SELECT o.order_id,o.title,o.description,o.category_id,NOW() FROM repair_order o WHERE o.order_no='WX202611250103' AND NOT EXISTS(SELECT 1 FROM repair_submission_version v WHERE v.order_id=o.order_id AND v.submitted_at IS NOT NULL);

INSERT IGNORE INTO repair_order(order_no,student_id,room_id,category_id,title,description,current_status,urgent,abnormal,reject_reason,rule_id,assignment_queued_at,manual_since,manual_reason)
SELECT 'WX202611250104',219,a.room_id,3,'楼道灯具不亮','本层楼道照明熄灭，开关无反应。','PENDING_MANUAL',1,1,NULL,@rule_id,NULL,NOW(),'NO_MATCH'
FROM v_accommodation_current a WHERE a.student_id=219 AND a.building_id=@building_id;
INSERT IGNORE INTO repair_submission_version(order_id,title,description,category_id,submitted_at)
SELECT o.order_id,o.title,o.description,o.category_id,NOW() FROM repair_order o WHERE o.order_no='WX202611250104' AND NOT EXISTS(SELECT 1 FROM repair_submission_version v WHERE v.order_id=o.order_id AND v.submitted_at IS NOT NULL);

INSERT IGNORE INTO repair_order(order_no,student_id,room_id,category_id,title,description,current_status,urgent,abnormal,reject_reason,rule_id,assignment_queued_at,manual_since,manual_reason)
SELECT 'WX202611250105',220,a.room_id,1,'公共洗手池漏水','洗手池下方接头漏水，需要关闭阀门后才能暂时停止。','PENDING_ASSIGN',0,0,NULL,@rule_id,NOW(),NULL,'OVERLOAD'
FROM v_accommodation_current a WHERE a.student_id=220 AND a.building_id=@building_id;
INSERT IGNORE INTO repair_submission_version(order_id,title,description,category_id,submitted_at)
SELECT o.order_id,o.title,o.description,o.category_id,NOW() FROM repair_order o WHERE o.order_no='WX202611250105' AND NOT EXISTS(SELECT 1 FROM repair_submission_version v WHERE v.order_id=o.order_id AND v.submitted_at IS NOT NULL);

INSERT IGNORE INTO repair_order(order_no,student_id,room_id,category_id,title,description,current_status,urgent,abnormal,reject_reason,rule_id,assignment_queued_at,manual_since,manual_reason)
SELECT 'WX202611250106',221,a.room_id,4,'宿舍门锁无法闭合','门锁舌片卡顿，关门后无法完全扣紧。','PENDING_ACCEPT',0,0,NULL,@rule_id,NULL,NULL,NULL
FROM v_accommodation_current a WHERE a.student_id=221 AND a.building_id=@building_id;
SET @order_accept=(SELECT order_id FROM repair_order WHERE order_no='WX202611250106');
INSERT IGNORE INTO repair_dispatch(order_id,repairer_user_id,dispatch_mode,dispatch_status,accept_deadline,repair_deadline)
SELECT @order_accept,@worker_id,'AUTO','PENDING',DATE_ADD(NOW(),INTERVAL 7 DAY),NULL WHERE @order_accept IS NOT NULL AND @worker_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM repair_dispatch WHERE order_id=@order_accept);

INSERT IGNORE INTO repair_order(order_no,student_id,room_id,category_id,title,description,current_status,urgent,abnormal,reject_reason,rule_id,assignment_queued_at,manual_since,manual_reason)
SELECT 'WX202611250107',222,a.room_id,5,'书桌抽屉滑轨损坏','抽屉拉出后无法复位，滑轨有明显松动。','ACCEPTED',0,0,NULL,@rule_id,NULL,NULL,NULL
FROM v_accommodation_current a WHERE a.student_id=222 AND a.building_id=@building_id;
SET @order_repairing=(SELECT order_id FROM repair_order WHERE order_no='WX202611250107');
INSERT IGNORE INTO repair_dispatch(order_id,repairer_user_id,dispatch_mode,dispatch_status,decided_at,accept_deadline,repair_deadline)
SELECT @order_repairing,@worker_id,'AUTO','ACCEPTED',NOW(),DATE_SUB(NOW(),INTERVAL 30 MINUTE),DATE_ADD(NOW(),INTERVAL 1 DAY) WHERE @order_repairing IS NOT NULL AND @worker_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM repair_dispatch WHERE order_id=@order_repairing);

INSERT IGNORE INTO repair_order(order_no,student_id,room_id,category_id,title,description,current_status,urgent,abnormal,reject_reason,rule_id,assignment_queued_at,manual_since,manual_reason)
SELECT 'WX202611250108',223,a.room_id,1,'卫生间漏水维修','水管接头需要更换，维修人员已到场处理。','DELAYED',0,0,NULL,@rule_id,NULL,NULL,NULL
FROM v_accommodation_current a WHERE a.student_id=223 AND a.building_id=@building_id;
SET @order_delay=(SELECT order_id FROM repair_order WHERE order_no='WX202611250108');
INSERT IGNORE INTO repair_dispatch(order_id,repairer_user_id,dispatch_mode,dispatch_status,decided_at,accept_deadline,repair_deadline)
SELECT @order_delay,@worker_id,'AUTO','ACCEPTED',NOW(),DATE_SUB(NOW(),INTERVAL 30 MINUTE),DATE_ADD(NOW(),INTERVAL 2 HOUR) WHERE @order_delay IS NOT NULL AND @worker_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM repair_dispatch WHERE order_id=@order_delay);
INSERT IGNORE INTO repair_delay_request(order_id,repairer_user_id,reason,expected_finish_at,current_status,created_at)
SELECT @order_delay,@worker_id,'需要更换同规格接头，配件正在调配。',DATE_ADD(NOW(),INTERVAL 8 HOUR),'PENDING',NOW() WHERE @order_delay IS NOT NULL AND @worker_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM repair_delay_request WHERE order_id=@order_delay AND reason='需要更换同规格接头，配件正在调配。');

INSERT IGNORE INTO repair_order(order_no,student_id,room_id,category_id,title,description,current_status,urgent,abnormal,reject_reason,rule_id,assignment_queued_at,manual_since,manual_reason)
SELECT 'WX202611250109',224,a.room_id,3,'公共区域照明故障','楼梯转角灯具已更换，等待学生确认维修结果。','REPAIRED',0,0,NULL,@rule_id,NULL,NULL,NULL
FROM v_accommodation_current a WHERE a.student_id=224 AND a.building_id=@building_id;
SET @order_repaired=(SELECT order_id FROM repair_order WHERE order_no='WX202611250109');
INSERT IGNORE INTO repair_dispatch(order_id,repairer_user_id,dispatch_mode,dispatch_status,decided_at,accept_deadline,repair_deadline)
SELECT @order_repaired,@worker_id,'MANUAL','ACCEPTED',NOW(),DATE_SUB(NOW(),INTERVAL 30 MINUTE),DATE_SUB(NOW(),INTERVAL 1 HOUR) WHERE @order_repaired IS NOT NULL AND @worker_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM repair_dispatch WHERE order_id=@order_repaired);
INSERT IGNORE INTO repair_result(order_id,repairer_user_id,result_text,created_at)
SELECT @order_repaired,@worker_id,'已更换灯管并检查开关，灯具恢复正常。',NOW() WHERE @order_repaired IS NOT NULL AND @worker_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM repair_result WHERE order_id=@order_repaired AND result_text='已更换灯管并检查开关，灯具恢复正常。');

INSERT IGNORE INTO repair_order(order_no,student_id,room_id,category_id,title,description,current_status,urgent,abnormal,reject_reason,rule_id,assignment_queued_at,manual_since,manual_reason,archived_at,archive_reason)
SELECT 'WX202611250110',225,a.room_id,4,'宿舍门锁更换','门锁已更换并完成开合检查。','ARCHIVED',0,0,NULL,@rule_id,NULL,NULL,NULL,NOW(),'EVALUATED'
FROM v_accommodation_current a WHERE a.student_id=225 AND a.building_id=@building_id;
SET @order_archived=(SELECT order_id FROM repair_order WHERE order_no='WX202611250110');
INSERT IGNORE INTO repair_dispatch(order_id,repairer_user_id,dispatch_mode,dispatch_status,decided_at,accept_deadline,repair_deadline)
SELECT @order_archived,@worker_id,'AUTO','ACCEPTED',NOW(),DATE_SUB(NOW(),INTERVAL 2 DAY),DATE_SUB(NOW(),INTERVAL 1 DAY) WHERE @order_archived IS NOT NULL AND @worker_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM repair_dispatch WHERE order_id=@order_archived);
INSERT IGNORE INTO repair_result(order_id,repairer_user_id,result_text,created_at)
SELECT @order_archived,@worker_id,'已更换门锁并完成安全检查。',DATE_SUB(NOW(),INTERVAL 1 DAY) WHERE @order_archived IS NOT NULL AND @worker_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM repair_result WHERE order_id=@order_archived AND result_text='已更换门锁并完成安全检查。');
INSERT IGNORE INTO repair_confirmation(order_id,confirmation_mode,confirmed_at)
SELECT @order_archived,'STUDENT',DATE_SUB(NOW(),INTERVAL 20 HOUR) WHERE @order_archived IS NOT NULL AND NOT EXISTS(SELECT 1 FROM repair_confirmation WHERE order_id=@order_archived);
INSERT IGNORE INTO repair_evaluation(order_id,score,comment)
SELECT @order_archived,5,'维修完成，使用正常。' WHERE @order_archived IS NOT NULL AND NOT EXISTS(SELECT 1 FROM repair_evaluation WHERE order_id=@order_archived);

INSERT IGNORE INTO repair_order(order_no,student_id,room_id,category_id,title,description,current_status,urgent,abnormal,reject_reason,rule_id,assignment_queued_at,manual_since,manual_reason)
SELECT 'WX202611250111',226,a.room_id,5,'书桌柜门松动','柜门铰链仍然松动，前次处理后问题没有解决。','PENDING_REVIEW',0,0,NULL,@rule_id,NULL,NULL,NULL
FROM v_accommodation_current a WHERE a.student_id=226 AND a.building_id=@building_id;
SET @order_rework=(SELECT order_id FROM repair_order WHERE order_no='WX202611250111');
INSERT IGNORE INTO repair_submission_version(order_id,title,description,category_id,submitted_at)
SELECT @order_rework,'书桌柜门松动','柜门铰链仍然松动，前次处理后问题没有解决。',5,NOW() WHERE @order_rework IS NOT NULL AND NOT EXISTS(SELECT 1 FROM repair_submission_version WHERE order_id=@order_rework AND submitted_at IS NOT NULL);
INSERT IGNORE INTO repair_rework_request(order_id,requester_user_id,reason,request_status,created_at)
SELECT @order_rework,o.student_id,'前次维修后柜门仍然松动，请重新检查铰链。','PENDING',NOW()
FROM repair_order o WHERE o.order_id=@order_rework
AND NOT EXISTS(SELECT 1 FROM repair_rework_request WHERE order_id=@order_rework AND reason='前次维修后柜门仍然松动，请重新检查铰链。');

INSERT IGNORE INTO repair_order(order_no,student_id,room_id,category_id,title,description,current_status,urgent,abnormal,reject_reason,rule_id,assignment_queued_at,manual_since,manual_reason)
SELECT 'WX202611250112',227,a.room_id,1,'洗手池延期申请待处理','延期申请尚未完成审核，原预计完成时间已经过去。','PENDING_MANUAL',0,1,NULL,@rule_id,NULL,NOW(),'DELAY_EXPIRED_UNREVIEWED'
FROM v_accommodation_current a WHERE a.student_id=227 AND a.building_id=@building_id;
SET @order_delay_expired=(SELECT order_id FROM repair_order WHERE order_no='WX202611250112');
INSERT IGNORE INTO repair_dispatch(order_id,repairer_user_id,dispatch_mode,dispatch_status,decided_at,accept_deadline,repair_deadline)
SELECT @order_delay_expired,@worker_id,'AUTO','DELAY_EXPIRED',NOW(),DATE_SUB(NOW(),INTERVAL 1 DAY),DATE_SUB(NOW(),INTERVAL 3 HOUR) WHERE @order_delay_expired IS NOT NULL AND @worker_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM repair_dispatch WHERE order_id=@order_delay_expired);
INSERT IGNORE INTO repair_delay_request(order_id,repairer_user_id,reason,expected_finish_at,current_status,created_at)
SELECT @order_delay_expired,@worker_id,'等待配件到达后完成更换。',DATE_SUB(NOW(),INTERVAL 1 HOUR),'PENDING',DATE_SUB(NOW(),INTERVAL 3 HOUR) WHERE @order_delay_expired IS NOT NULL AND @worker_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM repair_delay_request WHERE order_id=@order_delay_expired AND reason='等待配件到达后完成更换。');
