ALTER TABLE repair_rule
 ADD duty_phone VARCHAR(32) NOT NULL DEFAULT '',
 ADD no_match_minutes INT NOT NULL DEFAULT 30,
 ADD capacity_wait_minutes INT NOT NULL DEFAULT 60,
 ADD failed_dispatch_minutes INT NOT NULL DEFAULT 30,
 ADD overdue_repair_minutes INT NOT NULL DEFAULT 30,
 ADD admin_coordination_minutes INT NOT NULL DEFAULT 30;

ALTER TABLE repair_delay_request ADD retry_authorized_by BIGINT NULL;
ALTER TABLE repair_coordination_log ADD event_type VARCHAR(32) NOT NULL DEFAULT 'FOLLOWUP';
CREATE TABLE repair_emergency_call (
 call_id BIGINT PRIMARY KEY AUTO_INCREMENT,
 order_id BIGINT NOT NULL,
 received_at DATETIME NOT NULL,
 responder VARCHAR(80) NOT NULL,
 situation VARCHAR(500) NOT NULL,
 received_by BIGINT NOT NULL,
 recorded_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(order_id) REFERENCES repair_order(order_id)
);
