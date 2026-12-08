SET NAMES utf8mb4;
START TRANSACTION;

SET @building_id=(SELECT building_id FROM building WHERE building_id=11 LIMIT 1);
SET @worker_id=(SELECT p.repairer_user_id
  FROM repairer_profile p
  JOIN repairer_building_scope s ON s.repairer_user_id=p.repairer_user_id
  WHERE p.repairer_user_id=29 AND p.enabled=1 AND s.building_id=@building_id
  LIMIT 1);
SET @rule_id=(SELECT rule_id FROM repair_rule ORDER BY rule_id DESC LIMIT 1);

INSERT IGNORE INTO repair_order(order_no,student_id,room_id,category_id,title,description,current_status,urgent,abnormal,reject_reason,rule_id,assignment_queued_at)
SELECT 'WX202611260001',220,a.room_id,4,'宿舍门锁闭合不严','宿舍房门需要用力才能锁紧，门锁舌回弹不畅。','PENDING_ACCEPT',0,0,NULL,@rule_id,NOW()
FROM v_accommodation_current a
WHERE a.student_id=220 AND a.building_id=@building_id AND @worker_id IS NOT NULL;

SET @order_id=(SELECT order_id FROM repair_order WHERE order_no='WX202611260001' LIMIT 1);

INSERT INTO repair_submission_version(order_id,title,description,category_id,submitted_at)
SELECT o.order_id,o.title,o.description,o.category_id,NOW()
FROM repair_order o
WHERE o.order_id=@order_id
  AND o.current_status='PENDING_ACCEPT'
  AND NOT EXISTS(SELECT 1 FROM repair_submission_version v WHERE v.order_id=o.order_id AND v.submitted_at IS NOT NULL);

INSERT INTO repair_dispatch(order_id,repairer_user_id,dispatch_mode,dispatch_status,created_at,accept_deadline,repair_deadline)
SELECT o.order_id,@worker_id,'MANUAL','PENDING',NOW(),DATE_ADD(NOW(),INTERVAL 7 DAY),NULL
FROM repair_order o
WHERE o.order_id=@order_id
  AND o.current_status='PENDING_ACCEPT'
  AND @worker_id IS NOT NULL
  AND NOT EXISTS(SELECT 1 FROM repair_dispatch d WHERE d.order_id=o.order_id);

COMMIT;
