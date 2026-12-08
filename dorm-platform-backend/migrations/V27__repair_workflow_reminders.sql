SET @repair_review_escalation_exists=(
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='repair_rule' AND column_name='review_escalation_minutes'
);
SET @repair_review_escalation_sql=IF(
  @repair_review_escalation_exists=0,
  'ALTER TABLE repair_rule ADD COLUMN review_escalation_minutes INT NOT NULL DEFAULT 15 AFTER near_minutes',
  'SELECT 1'
);
PREPARE repair_review_escalation_statement FROM @repair_review_escalation_sql;
EXECUTE repair_review_escalation_statement;
DEALLOCATE PREPARE repair_review_escalation_statement;

SET @repair_reminder_repeat_exists=(
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='repair_rule' AND column_name='reminder_repeat_minutes'
);
SET @repair_reminder_repeat_sql=IF(
  @repair_reminder_repeat_exists=0,
  'ALTER TABLE repair_rule ADD COLUMN reminder_repeat_minutes INT NOT NULL DEFAULT 15 AFTER review_escalation_minutes',
  'SELECT 1'
);
PREPARE repair_reminder_repeat_statement FROM @repair_reminder_repeat_sql;
EXECUTE repair_reminder_repeat_statement;
DEALLOCATE PREPARE repair_reminder_repeat_statement;

SET @repair_manual_reminder_exists=(
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='repair_rule' AND column_name='manual_reminder_minutes'
);
SET @repair_manual_reminder_sql=IF(
  @repair_manual_reminder_exists=0,
  'ALTER TABLE repair_rule ADD COLUMN manual_reminder_minutes INT NOT NULL DEFAULT 30 AFTER reminder_repeat_minutes',
  'SELECT 1'
);
PREPARE repair_manual_reminder_statement FROM @repair_manual_reminder_sql;
EXECUTE repair_manual_reminder_statement;
DEALLOCATE PREPARE repair_manual_reminder_statement;

CREATE TABLE IF NOT EXISTS repair_workflow_reminder (
  reminder_id BIGINT NOT NULL AUTO_INCREMENT,
  reminder_key VARCHAR(180) NOT NULL,
  order_id BIGINT NOT NULL,
  reminder_type VARCHAR(40) NOT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (reminder_id),
  UNIQUE KEY uk_repair_workflow_reminder_key (reminder_key),
  KEY idx_repair_workflow_reminder_order (order_id, reminder_type, created_at),
  CONSTRAINT fk_repair_workflow_reminder_order FOREIGN KEY (order_id) REFERENCES repair_order(order_id)
);
