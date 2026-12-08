SET @repair_requester_exists=(SELECT COUNT(*) FROM information_schema.columns
 WHERE table_schema=DATABASE() AND table_name='repair_rework_request' AND column_name='requester_user_id');
SET @repair_requester_sql=IF(@repair_requester_exists=0,
 'ALTER TABLE repair_rework_request ADD COLUMN requester_user_id BIGINT NULL AFTER order_id',
 'SELECT 1');
PREPARE repair_requester_statement FROM @repair_requester_sql;
EXECUTE repair_requester_statement;
DEALLOCATE PREPARE repair_requester_statement;
UPDATE repair_rework_request x JOIN repair_order o ON o.order_id=x.order_id
 SET x.requester_user_id=o.student_id WHERE x.requester_user_id IS NULL;
ALTER TABLE repair_rework_request MODIFY requester_user_id BIGINT NOT NULL;
