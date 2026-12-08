-- Older clients uploaded photos immediately before submitting the form.
-- Recover only same-order, same-uploader, unique exact timestamp matches.
INSERT IGNORE INTO repair_rework_photo (request_id,file_id)
SELECT MIN(r.request_id), a.file_id
FROM repair_attachment a
JOIN file_resource f ON f.file_id=a.file_id
JOIN repair_rework_request r ON r.order_id=a.order_id AND r.requester_user_id=f.uploader_user_id AND r.created_at=f.created_at
WHERE a.purpose='REWORK' AND NOT EXISTS (
    SELECT 1 FROM repair_rework_photo p JOIN repair_rework_request existing ON existing.request_id=p.request_id
    WHERE p.file_id=a.file_id AND existing.order_id=a.order_id)
GROUP BY a.order_id,a.file_id HAVING COUNT(*)=1;

INSERT IGNORE INTO repair_result_photo (result_id,file_id)
SELECT MIN(r.result_id), a.file_id
FROM repair_attachment a
JOIN file_resource f ON f.file_id=a.file_id
JOIN repair_result r ON r.order_id=a.order_id AND r.repairer_user_id=f.uploader_user_id AND r.created_at=f.created_at
WHERE a.purpose='RESULT' AND NOT EXISTS (
    SELECT 1 FROM repair_result_photo p JOIN repair_result existing ON existing.result_id=p.result_id
    WHERE p.file_id=a.file_id AND existing.order_id=a.order_id)
GROUP BY a.order_id,a.file_id HAVING COUNT(*)=1;
