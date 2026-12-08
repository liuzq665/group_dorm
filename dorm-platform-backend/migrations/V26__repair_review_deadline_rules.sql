SET @repair_review_minutes_exists=(
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='repair_rule' AND column_name='review_minutes'
);
SET @repair_near_minutes_exists=(
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='repair_rule' AND column_name='near_minutes'
);
SET @repair_review_columns_sql=IF(
  @repair_review_minutes_exists=0 AND @repair_near_minutes_exists=0,
  'ALTER TABLE repair_rule ADD COLUMN review_minutes INT NOT NULL DEFAULT 120, ADD COLUMN near_minutes INT NOT NULL DEFAULT 30',
  IF(@repair_review_minutes_exists=0,
    'ALTER TABLE repair_rule ADD COLUMN review_minutes INT NOT NULL DEFAULT 120',
    IF(@repair_near_minutes_exists=0,
      'ALTER TABLE repair_rule ADD COLUMN near_minutes INT NOT NULL DEFAULT 30',
      'SELECT 1'))
);
PREPARE repair_review_columns_statement FROM @repair_review_columns_sql;
EXECUTE repair_review_columns_statement;
DEALLOCATE PREPARE repair_review_columns_statement;
