SET @manual_reason_column_exists=(
  SELECT COUNT(*)
  FROM information_schema.columns
  WHERE table_schema=DATABASE()
    AND table_name='repair_order'
    AND column_name='manual_reason'
);
SET @manual_reason_column_sql=IF(
  @manual_reason_column_exists=0,
  'ALTER TABLE repair_order ADD COLUMN manual_reason VARCHAR(80) NULL AFTER current_status',
  'SELECT 1'
);
PREPARE manual_reason_column_statement FROM @manual_reason_column_sql;
EXECUTE manual_reason_column_statement;
DEALLOCATE PREPARE manual_reason_column_statement;

CREATE OR REPLACE VIEW v_repair_order_dashboard AS
SELECT ro.order_id,ro.order_no,ro.student_id,ro.room_id,ro.category_id,ro.title,ro.description,
       ro.urgent,ro.current_status,ro.manual_reason,ro.abnormal,ro.reject_reason,ro.created_at,ro.updated_at,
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
