CREATE TABLE IF NOT EXISTS repair_rule_work_period (
  rule_id BIGINT NOT NULL,
  day_type VARCHAR(16) NOT NULL,
  segment_code VARCHAR(16) NOT NULL,
  start_time TIME NOT NULL,
  end_time TIME NOT NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  PRIMARY KEY (rule_id,day_type,segment_code),
  CONSTRAINT fk_repair_rule_work_period_rule FOREIGN KEY (rule_id) REFERENCES repair_rule(rule_id),
  CONSTRAINT chk_repair_work_period_day CHECK (day_type IN ('DAILY','WEEKEND','HOLIDAY')),
  CONSTRAINT chk_repair_work_period_segment CHECK (segment_code IN ('MORNING','AFTERNOON','EVENING')),
  CONSTRAINT chk_repair_work_period_range CHECK (start_time<end_time)
);

INSERT IGNORE INTO repair_rule_work_period(rule_id,day_type,segment_code,start_time,end_time,enabled)
SELECT r.rule_id,p.day_type,p.segment_code,p.start_time,p.end_time,1
FROM repair_rule r
CROSS JOIN (
  SELECT 'DAILY' day_type,'MORNING' segment_code,'08:00:00' start_time,'12:00:00' end_time UNION ALL
  SELECT 'DAILY','AFTERNOON','13:00:00','17:30:00' UNION ALL
  SELECT 'DAILY','EVENING','18:30:00','21:00:00' UNION ALL
  SELECT 'WEEKEND','MORNING','09:00:00','12:00:00' UNION ALL
  SELECT 'WEEKEND','AFTERNOON','13:00:00','17:00:00' UNION ALL
  SELECT 'WEEKEND','EVENING','18:30:00','20:30:00' UNION ALL
  SELECT 'HOLIDAY','MORNING','09:00:00','12:00:00' UNION ALL
  SELECT 'HOLIDAY','AFTERNOON','14:00:00','17:00:00' UNION ALL
  SELECT 'HOLIDAY','EVENING','18:00:00','20:00:00'
) p;

CREATE TABLE IF NOT EXISTS repair_calendar_exception (
  calendar_date DATE NOT NULL,
  day_type VARCHAR(16) NOT NULL,
  description VARCHAR(160) NOT NULL,
  created_by BIGINT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (calendar_date),
  KEY idx_repair_calendar_exception_type (day_type,calendar_date),
  CONSTRAINT fk_repair_calendar_exception_creator FOREIGN KEY (created_by) REFERENCES person(person_id),
  CONSTRAINT chk_repair_calendar_exception_type CHECK (day_type IN ('DAILY','WEEKEND','HOLIDAY'))
);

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
