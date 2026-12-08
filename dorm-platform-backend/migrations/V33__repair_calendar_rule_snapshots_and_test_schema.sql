CREATE TABLE IF NOT EXISTS repair_calendar_exception_rule (
  rule_id BIGINT NOT NULL,
  calendar_date DATE NOT NULL,
  day_type VARCHAR(16) NOT NULL,
  description VARCHAR(160) NOT NULL,
  created_by BIGINT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (rule_id,calendar_date),
  KEY idx_repair_calendar_exception_rule_type (rule_id,day_type,calendar_date),
  CONSTRAINT fk_repair_calendar_exception_rule_version FOREIGN KEY (rule_id) REFERENCES repair_rule(rule_id),
  CONSTRAINT fk_repair_calendar_exception_rule_creator FOREIGN KEY (created_by) REFERENCES person(person_id),
  CONSTRAINT chk_repair_calendar_exception_rule_type CHECK (day_type IN ('DAILY','WEEKEND','HOLIDAY'))
);

INSERT IGNORE INTO repair_calendar_exception_rule(rule_id,calendar_date,day_type,description,created_by,created_at,updated_at)
SELECT r.rule_id,e.calendar_date,e.day_type,e.description,e.created_by,e.created_at,e.updated_at
FROM repair_rule r
CROSS JOIN repair_calendar_exception e;

SET @repair_room_gender_column_exists=(
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='dorm_room' AND column_name='gender_limit'
);
SET @repair_room_gender_ddl=IF(@repair_room_gender_column_exists=0,
  'ALTER TABLE dorm_room ADD COLUMN gender_limit VARCHAR(16) NULL',
  'SELECT 1'
);
PREPARE repair_room_gender_stmt FROM @repair_room_gender_ddl;
EXECUTE repair_room_gender_stmt;
DEALLOCATE PREPARE repair_room_gender_stmt;
UPDATE dorm_room r
JOIN building b ON b.building_id=r.building_id
SET r.gender_limit=b.gender_limit
WHERE r.gender_limit IS NULL OR r.gender_limit='';
