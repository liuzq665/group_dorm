SET NAMES utf8mb4;
START TRANSACTION;

UPDATE repair_order
SET current_status='PENDING_ASSIGN',
    manual_since=NULL,
    assignment_queued_at=COALESCE(assignment_queued_at,manual_since,NOW()),
    abnormal=1
WHERE current_status='PENDING_MANUAL'
  AND manual_reason='DISPATCH_FAILED';

UPDATE repair_order
SET title=CASE order_no
        WHEN 'WX202611250001' THEN '床边插座间歇断电'
        WHEN 'WX202611250002' THEN '卫生间水管接头更换'
        ELSE title
    END,
    description=CASE order_no
        WHEN 'WX202611250001' THEN '床边插座间歇断电，插头插紧后仍无法稳定供电。'
        WHEN 'WX202611250002' THEN '卫生间水管更换过程中发现接口规格不符，需确认配件后完成维修。'
        ELSE description
    END
WHERE order_no IN ('WX202611250001','WX202611250002')
  AND title LIKE 'CODEX-DEMO-%';

UPDATE repair_submission_version v
JOIN repair_order o ON o.order_id=v.order_id
SET v.title=o.title,
    v.description=o.description
WHERE o.order_no IN ('WX202611250001','WX202611250002')
  AND v.title LIKE 'CODEX-DEMO-%';

COMMIT;
