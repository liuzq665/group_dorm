ALTER TABLE repair_delay_request
  ADD COLUMN dispatch_id BIGINT NULL,
  ADD COLUMN result_id BIGINT NULL,
  ADD COLUMN supplement_reason VARCHAR(500) NULL,
  ADD COLUMN supplement_reviewer_id BIGINT NULL;

UPDATE repair_delay_request x
SET dispatch_id = (SELECT MAX(d.dispatch_id) FROM repair_dispatch d
                   WHERE d.order_id=x.order_id AND d.repairer_user_id=x.repairer_user_id
                     AND d.created_at<=x.created_at);

UPDATE repair_delay_request x
SET result_id = (SELECT MIN(r.result_id) FROM repair_result r
                 WHERE r.order_id=x.order_id AND r.repairer_user_id=x.repairer_user_id
                   AND r.created_at>=x.created_at)
WHERE x.current_status='PENDING';
