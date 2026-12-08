CREATE TABLE IF NOT EXISTS repair_coordination_log (
  coordination_id BIGINT NOT NULL AUTO_INCREMENT,
  order_id BIGINT NOT NULL,
  operator_user_id BIGINT NOT NULL,
  note VARCHAR(500) NOT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (coordination_id),
  KEY idx_repair_coordination_order_date (order_id, created_at),
  CONSTRAINT fk_repair_coordination_order FOREIGN KEY (order_id) REFERENCES repair_order(order_id),
  CONSTRAINT fk_repair_coordination_operator FOREIGN KEY (operator_user_id) REFERENCES person(person_id)
);
