ALTER TABLE repair_delay_request
  MODIFY COLUMN expected_finish_at DATETIME NULL,
  ADD COLUMN requested_minutes INT NULL AFTER reason,
  ADD COLUMN supplement_count TINYINT UNSIGNED NOT NULL DEFAULT 0 AFTER original_repair_deadline,
  ADD COLUMN supplement_original_minutes INT NULL AFTER supplement_count,
  ADD COLUMN supplement_requested_at DATETIME NULL AFTER supplement_original_minutes,
  ADD COLUMN supplement_submitted_at DATETIME NULL AFTER supplement_requested_at,
  ADD COLUMN supplement_deadline DATETIME NULL AFTER supplement_submitted_at;

UPDATE repair_delay_request
SET requested_minutes = GREATEST(1, TIMESTAMPDIFF(MINUTE, original_repair_deadline, expected_finish_at))
WHERE requested_minutes IS NULL
  AND original_repair_deadline IS NOT NULL
  AND expected_finish_at IS NOT NULL;

UPDATE repair_dispatch d
JOIN repair_order o ON o.order_id = d.order_id
SET d.dispatch_status = 'ACCEPTED',
    o.current_status = 'ACCEPTED',
    o.manual_reason = NULL,
    o.manual_since = NULL,
    o.abnormal = 1
WHERE o.current_status = 'PENDING_MANUAL'
  AND d.dispatch_status = 'REPAIR_TIMEOUT';

UPDATE repair_dispatch d
JOIN repair_order o ON o.order_id = d.order_id
JOIN repair_delay_request x ON x.order_id = o.order_id AND x.current_status = 'PENDING'
SET d.dispatch_status = 'ACCEPTED',
    o.current_status = 'DELAYED',
    o.manual_reason = NULL,
    o.manual_since = NULL,
    o.abnormal = 1
WHERE o.current_status = 'PENDING_MANUAL'
  AND d.dispatch_status = 'DELAY_EXPIRED';

UPDATE repair_order
SET current_status = 'PENDING_ASSIGN',
    assignment_queued_at = COALESCE(assignment_queued_at, manual_since, updated_at, NOW()),
    manual_since = NULL,
    manual_reason = CASE
      WHEN manual_reason IN ('NO_MATCH', 'NO_CANDIDATE') THEN 'NO_MATCH'
      WHEN manual_reason IN ('OVERLOAD') THEN 'OVERLOAD'
      WHEN manual_reason IN ('DISPATCH_FAILED', 'MANUAL_REJECTED', 'MANUAL_TIMEOUT') THEN 'DISPATCH_FAILED'
      WHEN manual_reason = 'REWORK' THEN NULL
      ELSE manual_reason
    END
WHERE current_status = 'PENDING_MANUAL';
