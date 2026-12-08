START TRANSACTION;
CREATE TEMPORARY TABLE manual_repair_round AS
 SELECT o.order_id,MAX(d.dispatch_id) dispatch_id
 FROM repair_order o JOIN repair_dispatch d ON d.order_id=o.order_id
 WHERE o.current_status='PENDING_MANUAL'
 AND o.manual_reason IN ('REPAIR_TIMEOUT','DELAY_EXPIRED_UNREVIEWED')
 GROUP BY o.order_id;

UPDATE repair_order o JOIN manual_repair_round r ON r.order_id=o.order_id
 JOIN repair_dispatch d ON d.dispatch_id=r.dispatch_id
 LEFT JOIN repair_delay_request x ON x.order_id=o.order_id AND x.current_status='PENDING'
 SET o.current_status=IF(x.request_id IS NULL,'ACCEPTED','DELAYED'),
     o.manual_reason=NULL,o.manual_since=NULL,d.dispatch_status='ACCEPTED'
 WHERE d.dispatch_status IN ('REPAIR_TIMEOUT','DELAY_EXPIRED','ACCEPTED');
UPDATE repair_delay_request x JOIN manual_repair_round r ON r.order_id=x.order_id
 JOIN repair_dispatch d ON d.dispatch_id=r.dispatch_id AND d.repairer_user_id=x.repairer_user_id
 SET x.dispatch_id=r.dispatch_id WHERE x.current_status='PENDING' AND x.dispatch_id IS NULL;
UPDATE repair_order SET current_status='PENDING_ASSIGN',
 assignment_queued_at=COALESCE(assignment_queued_at,manual_since,updated_at),manual_since=NULL
 WHERE current_status='PENDING_MANUAL' AND manual_reason IN ('NO_MATCH','OVERLOAD','DISPATCH_FAILED');
DROP TEMPORARY TABLE manual_repair_round;
COMMIT;
