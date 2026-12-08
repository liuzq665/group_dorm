CREATE TABLE IF NOT EXISTS user_notification_preference (
  user_id BIGINT NOT NULL,
  channel VARCHAR(24) NOT NULL,
  enabled TINYINT NOT NULL DEFAULT 0,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (user_id,channel),
  CONSTRAINT fk_notification_preference_user FOREIGN KEY (user_id) REFERENCES person(person_id),
  CONSTRAINT chk_notification_preference_channel CHECK (channel IN ('SMS','WECHAT_SUBSCRIBE'))
);

CREATE TABLE IF NOT EXISTS user_notification_binding (
  binding_id BIGINT NOT NULL AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  channel VARCHAR(24) NOT NULL,
  external_id VARCHAR(160) NOT NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  bound_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (binding_id),
  UNIQUE KEY uk_notification_binding_channel_user (user_id,channel),
  UNIQUE KEY uk_notification_binding_external (channel,external_id),
  CONSTRAINT fk_notification_binding_user FOREIGN KEY (user_id) REFERENCES person(person_id),
  CONSTRAINT chk_notification_binding_channel CHECK (channel IN ('WECHAT_SUBSCRIBE'))
);

CREATE TABLE IF NOT EXISTS notification_delivery (
  delivery_id BIGINT NOT NULL AUTO_INCREMENT,
  message_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  channel VARCHAR(24) NOT NULL,
  delivery_status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
  attempt_count INT NOT NULL DEFAULT 0,
  next_attempt_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  provider_message_id VARCHAR(160) NULL,
  last_error VARCHAR(1000) NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  delivered_at DATETIME NULL,
  PRIMARY KEY (delivery_id),
  UNIQUE KEY uk_notification_delivery_target (message_id,user_id,channel),
  KEY idx_notification_delivery_pending (delivery_status,next_attempt_at,delivery_id),
  CONSTRAINT fk_notification_delivery_message FOREIGN KEY (message_id) REFERENCES site_message(message_id),
  CONSTRAINT fk_notification_delivery_user FOREIGN KEY (user_id) REFERENCES person(person_id),
  CONSTRAINT chk_notification_delivery_channel CHECK (channel IN ('SMS','WECHAT_SUBSCRIBE')),
  CONSTRAINT chk_notification_delivery_status CHECK (delivery_status IN ('PENDING','SENDING','SENT','FAILED','SKIPPED'))
);
