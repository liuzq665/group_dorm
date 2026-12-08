START TRANSACTION;

CREATE TEMPORARY TABLE zhishan_repair_copy (order_no VARCHAR(40) PRIMARY KEY,title VARCHAR(120),description VARCHAR(255)) DEFAULT CHARSET=utf8mb4;
INSERT INTO zhishan_repair_copy VALUES
('WX202611250101','卫生间水龙头持续漏水','水龙头关闭后仍有持续滴水，地面容易积水。'),
('WX202611250102','宿舍插座接触不良','书桌旁插座偶尔断电，插头需要反复调整才能使用。'),
('WX202611250103','书桌插座无法通电','插座面板完整，但接入台灯后没有电。'),
('WX202611250104','楼道灯具不亮','本层楼道照明熄灭，开关无反应。'),
('WX202611250105','公共洗手池漏水','洗手池下方接头漏水，需要关闭阀门后才能暂时停止。'),
('WX202611250106','宿舍门锁无法闭合','门锁舌片卡顿，关门后无法完全扣紧。'),
('WX202611250107','书桌抽屉滑轨损坏','抽屉拉出后无法复位，滑轨有明显松动。'),
('WX202611250108','卫生间漏水维修','水管接头需要更换，维修人员已到场处理。'),
('WX202611250109','公共区域照明故障','楼梯转角灯具已更换，等待学生确认维修结果。'),
('WX202611250110','宿舍门锁更换','门锁已更换并完成开合检查。'),
('WX202611250111','书桌柜门松动','柜门铰链仍然松动，前次处理后问题没有解决。'),
('WX202611250112','洗手池维修延期申请','延期申请尚未完成审核，申请预计完成时间已过。');
UPDATE repair_order o JOIN zhishan_repair_copy c ON c.order_no=o.order_no
JOIN dorm_room r ON r.room_id=o.room_id AND r.building_id=11
SET o.title=IF(o.title REGEXP '^[?]+$',c.title,o.title),
    o.description=IF(o.description REGEXP '^[?]+$',c.description,o.description);
UPDATE repair_submission_version v JOIN repair_order o ON o.order_id=v.order_id
JOIN zhishan_repair_copy c ON c.order_no=o.order_no
JOIN dorm_room r ON r.room_id=o.room_id AND r.building_id=11
SET v.title=IF(v.title REGEXP '^[?]+$',c.title,v.title),
    v.description=IF(v.description REGEXP '^[?]+$',c.description,v.description);
UPDATE repair_result x JOIN repair_order o ON o.order_id=x.order_id
SET x.result_text=CASE o.order_no WHEN 'WX202611250109' THEN '已更换灯管并检查开关，照明恢复。' ELSE '已更换门锁并完成安全检查。' END
WHERE o.order_no IN ('WX202611250109','WX202611250110') AND x.result_text REGEXP '^[?]+$';
UPDATE repair_delay_request d JOIN repair_order o ON o.order_id=d.order_id
SET d.reason='等待同规格配件到达后更换接头。'
WHERE o.order_no IN ('WX202611250108','WX202611250112') AND d.reason REGEXP '^[?]+$';
UPDATE repair_rework_request d JOIN repair_order o ON o.order_id=d.order_id
SET d.reason='前次维修后柜门仍然松动，请重新检查铰链。'
WHERE o.order_no='WX202611250111' AND d.reason REGEXP '^[?]+$';
UPDATE repair_evaluation e JOIN repair_order o ON o.order_id=e.order_id
SET e.comment='维修完成，使用正常。'
WHERE o.order_no='WX202611250110' AND e.comment REGEXP '^[?]+$';

SET @flow_reviewer=(SELECT manager_user_id FROM manager_building_scope WHERE building_id=11 AND manager_user_id=28);
SET @flow_worker=(SELECT repairer_user_id FROM repairer_building_scope WHERE building_id=11 AND repairer_user_id=29);
SET @flow_rule=(SELECT rule_id FROM repair_rule ORDER BY rule_id DESC LIMIT 1);
INSERT IGNORE INTO repair_order(order_no,student_id,room_id,category_id,title,description,current_status,urgent,rule_id,reject_reason)
SELECT 'WX202611250113',a.student_id,a.room_id,2,'床边插座时通时断','插座使用时偶尔断电。','PENDING_EDIT',0,@flow_rule,'请补充插座的具体位置，说明是否只有这个插座断电。'
FROM v_accommodation_current a WHERE a.student_id=216 AND a.building_id=11 AND @flow_reviewer IS NOT NULL;
INSERT INTO repair_submission_version(order_id,title,description,category_id,submitted_at)
SELECT o.order_id,o.title,o.description,o.category_id,NOW() FROM repair_order o
WHERE o.order_no='WX202611250113' AND o.current_status='PENDING_EDIT'
AND NOT EXISTS(SELECT 1 FROM repair_submission_version v WHERE v.order_id=o.order_id);
INSERT INTO repair_audit(order_id,reviewer_user_id,result,reason)
SELECT o.order_id,@flow_reviewer,'RETURNED',o.reject_reason FROM repair_order o
WHERE o.order_no='WX202611250113' AND @flow_reviewer IS NOT NULL AND o.current_status='PENDING_EDIT'
AND NOT EXISTS(SELECT 1 FROM repair_audit a WHERE a.order_id=o.order_id);

INSERT IGNORE INTO repair_order(order_no,student_id,room_id,category_id,title,description,current_status,urgent,rule_id)
SELECT 'WX202611250114',a.student_id,a.room_id,1,'洗手台排水已疏通','洗手台排水缓慢，积水下不去。','REPAIRED',0,@flow_rule
FROM v_accommodation_current a WHERE a.student_id=217 AND a.building_id=11 AND @flow_worker IS NOT NULL;
INSERT INTO repair_dispatch(order_id,repairer_user_id,dispatch_mode,dispatch_status,created_at,decided_at,accept_deadline,repair_deadline)
SELECT o.order_id,@flow_worker,'MANUAL','ACCEPTED',NOW()-INTERVAL 3 HOUR,NOW()-INTERVAL 2 HOUR,NOW()-INTERVAL 1 HOUR,NOW()+INTERVAL 1 DAY
FROM repair_order o WHERE o.order_no='WX202611250114' AND @flow_worker IS NOT NULL
AND NOT EXISTS(SELECT 1 FROM repair_dispatch d WHERE d.order_id=o.order_id);
INSERT INTO repair_result(order_id,repairer_user_id,result_text)
SELECT o.order_id,@flow_worker,'已清理排水管内堵塞物，放水检查后排水顺畅。' FROM repair_order o
WHERE o.order_no='WX202611250114' AND @flow_worker IS NOT NULL
AND NOT EXISTS(SELECT 1 FROM repair_result rr WHERE rr.order_id=o.order_id);

INSERT INTO repair_dispatch(order_id,repairer_user_id,dispatch_mode,dispatch_status,created_at,decided_at,accept_deadline,repair_deadline)
SELECT o.order_id,@flow_worker,'MANUAL','ACCEPTED',x.created_at-INTERVAL 5 HOUR,
 x.created_at-INTERVAL 4 HOUR,x.created_at-INTERVAL 3 HOUR,x.created_at-INTERVAL 1 HOUR
FROM repair_order o JOIN repair_rework_request x ON x.order_id=o.order_id AND x.request_status='PENDING'
WHERE o.order_no='WX202611250111' AND o.current_status='PENDING_REVIEW' AND @flow_worker IS NOT NULL
AND NOT EXISTS(SELECT 1 FROM repair_dispatch d WHERE d.order_id=o.order_id);
INSERT INTO repair_result(order_id,repairer_user_id,result_text,created_at)
SELECT o.order_id,@flow_worker,'已紧固柜门铰链并检查开合，柜门可正常关闭。',x.created_at-INTERVAL 2 HOUR
FROM repair_order o JOIN repair_rework_request x ON x.order_id=o.order_id AND x.request_status='PENDING'
WHERE o.order_no='WX202611250111' AND o.current_status='PENDING_REVIEW' AND @flow_worker IS NOT NULL
AND NOT EXISTS(SELECT 1 FROM repair_result rr WHERE rr.order_id=o.order_id);

DROP TEMPORARY TABLE zhishan_repair_copy;
COMMIT;
