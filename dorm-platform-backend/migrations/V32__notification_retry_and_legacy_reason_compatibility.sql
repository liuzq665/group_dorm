ALTER TABLE notification_delivery DROP CHECK chk_notification_delivery_status;
ALTER TABLE notification_delivery ADD CONSTRAINT chk_notification_delivery_status
  CHECK (delivery_status IN ('PENDING','SENDING','SENT','FAILED','SKIPPED'));

UPDATE repair_order
SET manual_reason='NO_MATCH'
WHERE manual_reason='NO_CANDIDATE';
