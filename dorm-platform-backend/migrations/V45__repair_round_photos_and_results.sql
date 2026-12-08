-- Some installations retained the legacy single-result index after V21.
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='repair_result' AND index_name='idx_repair_result_order_created'), 'SELECT 1', 'ALTER TABLE repair_result ADD INDEX idx_repair_result_order_created(order_id,created_at,result_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='repair_result' AND index_name='order_id' AND non_unique=0), 'ALTER TABLE repair_result DROP INDEX order_id', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS repair_result_photo (
    result_id BIGINT NOT NULL,
    file_id BIGINT NOT NULL,
    PRIMARY KEY(result_id,file_id),
    FOREIGN KEY(result_id) REFERENCES repair_result(result_id) ON DELETE CASCADE,
    FOREIGN KEY(file_id) REFERENCES file_resource(file_id) ON DELETE CASCADE
);
CREATE TABLE IF NOT EXISTS repair_rework_photo (
    request_id BIGINT NOT NULL,
    file_id BIGINT NOT NULL,
    PRIMARY KEY(request_id,file_id),
    FOREIGN KEY(request_id) REFERENCES repair_rework_request(request_id) ON DELETE CASCADE,
    FOREIGN KEY(file_id) REFERENCES file_resource(file_id) ON DELETE CASCADE
);
-- Only assign historical photos when there is a single possible owner.
INSERT IGNORE INTO repair_result_photo
SELECT r.result_id,a.file_id FROM repair_attachment a JOIN repair_result r ON r.order_id=a.order_id
WHERE a.purpose='RESULT' AND NOT EXISTS (SELECT 1 FROM repair_result other WHERE other.order_id=r.order_id AND other.result_id<>r.result_id);
INSERT IGNORE INTO repair_rework_photo
SELECT r.request_id,a.file_id FROM repair_attachment a JOIN repair_rework_request r ON r.order_id=a.order_id
WHERE a.purpose='REWORK' AND NOT EXISTS (SELECT 1 FROM repair_rework_request other WHERE other.order_id=r.order_id AND other.request_id<>r.request_id);
