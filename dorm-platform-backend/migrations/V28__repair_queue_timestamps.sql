SET @repair_assignment_queued_exists=(
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='repair_order' AND column_name='assignment_queued_at'
);
SET @repair_assignment_queued_sql=IF(
  @repair_assignment_queued_exists=0,
  'ALTER TABLE repair_order ADD COLUMN assignment_queued_at DATETIME NULL AFTER manual_reason',
  'SELECT 1'
);
PREPARE repair_assignment_queued_statement FROM @repair_assignment_queued_sql;
EXECUTE repair_assignment_queued_statement;
DEALLOCATE PREPARE repair_assignment_queued_statement;

SET @repair_manual_since_exists=(
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='repair_order' AND column_name='manual_since'
);
SET @repair_manual_since_sql=IF(
  @repair_manual_since_exists=0,
  'ALTER TABLE repair_order ADD COLUMN manual_since DATETIME NULL AFTER assignment_queued_at',
  'SELECT 1'
);
PREPARE repair_manual_since_statement FROM @repair_manual_since_sql;
EXECUTE repair_manual_since_statement;
DEALLOCATE PREPARE repair_manual_since_statement;

UPDATE repair_order
SET assignment_queued_at=COALESCE(assignment_queued_at,updated_at,created_at)
WHERE current_status='PENDING_ASSIGN';

UPDATE repair_order
SET manual_since=COALESCE(manual_since,updated_at,created_at)
WHERE current_status='PENDING_MANUAL';

SET @repair_assignment_index_exists=(
  SELECT COUNT(*) FROM information_schema.statistics
  WHERE table_schema=DATABASE() AND table_name='repair_order' AND index_name='idx_repair_assignment_queue'
);
SET @repair_assignment_index_sql=IF(
  @repair_assignment_index_exists=0,
  'CREATE INDEX idx_repair_assignment_queue ON repair_order(current_status,assignment_queued_at,urgent,order_id)',
  'SELECT 1'
);
PREPARE repair_assignment_index_statement FROM @repair_assignment_index_sql;
EXECUTE repair_assignment_index_statement;
DEALLOCATE PREPARE repair_assignment_index_statement;

SET @repair_manual_index_exists=(
  SELECT COUNT(*) FROM information_schema.statistics
  WHERE table_schema=DATABASE() AND table_name='repair_order' AND index_name='idx_repair_manual_since'
);
SET @repair_manual_index_sql=IF(
  @repair_manual_index_exists=0,
  'CREATE INDEX idx_repair_manual_since ON repair_order(current_status,manual_since,order_id)',
  'SELECT 1'
);
PREPARE repair_manual_index_statement FROM @repair_manual_index_sql;
EXECUTE repair_manual_index_statement;
DEALLOCATE PREPARE repair_manual_index_statement;

CREATE OR REPLACE VIEW v_repair_order_dashboard AS
SELECT ro.order_id,ro.order_no,ro.student_id,ro.room_id,ro.category_id,ro.title,ro.description,
       ro.urgent,ro.current_status,ro.manual_reason,ro.assignment_queued_at,ro.manual_since,ro.abnormal,ro.reject_reason,ro.created_at,ro.updated_at,
       ro.parent_order_id,ro.rule_id,ro.archived_at,ro.archive_reason,
       s.student_name,r.building_id,r.room_no,b.building_name,c.category_name,c.work_type_id,w.work_type_name,
       rd.dispatch_id,rd.repairer_user_id,rp.repairer_name,rd.accept_deadline,rd.repair_deadline,
       rr.result_text,ev.score,ev.comment,
       (SELECT COUNT(*) FROM repair_dispatch x WHERE x.order_id=ro.order_id AND x.dispatch_status='REJECTED') reject_count,
       (SELECT COUNT(*) FROM repair_dispatch x WHERE x.order_id=ro.order_id AND x.dispatch_status='TIMEOUT') accept_timeout_count,
       (SELECT COUNT(*) FROM repair_exception x WHERE x.order_id=ro.order_id AND x.exception_type='REPAIR_TIMEOUT') repair_timeout_count
  FROM repair_order ro
  JOIN student s ON s.student_id=ro.student_id
  JOIN dorm_room r ON r.room_id=ro.room_id
  JOIN building b ON b.building_id=r.building_id
  LEFT JOIN fault_category c ON c.category_id=ro.category_id
  LEFT JOIN repair_work_type w ON w.work_type_id=c.work_type_id
  LEFT JOIN repair_dispatch rd ON rd.dispatch_id=(SELECT MAX(x.dispatch_id) FROM repair_dispatch x WHERE x.order_id=ro.order_id AND x.dispatch_status IN ('PENDING','ACCEPTED'))
  LEFT JOIN repairer_profile rp ON rp.repairer_user_id=rd.repairer_user_id
  LEFT JOIN repair_result rr ON rr.result_id=(SELECT MAX(x.result_id) FROM repair_result x WHERE x.order_id=ro.order_id)
  LEFT JOIN repair_evaluation ev ON ev.order_id=ro.order_id;
