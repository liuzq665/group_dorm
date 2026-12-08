CREATE TABLE IF NOT EXISTS user_notification_subscription_quota (
  user_id BIGINT NOT NULL,
  template_id VARCHAR(128) NOT NULL,
  remaining_count INT NOT NULL DEFAULT 0,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (user_id,template_id),
  CONSTRAINT fk_notification_subscription_quota_user FOREIGN KEY (user_id) REFERENCES person(person_id),
  CONSTRAINT chk_notification_subscription_quota_nonnegative CHECK (remaining_count>=0)
);
