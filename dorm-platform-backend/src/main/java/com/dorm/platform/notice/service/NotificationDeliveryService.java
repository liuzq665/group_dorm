package com.dorm.platform.notice.service;

import com.dorm.platform.common.BizException;
import com.dorm.platform.common.SqlStore;
import com.dorm.platform.security.CurrentUser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.time.format.DateTimeFormatter;

import static com.dorm.platform.common.Input.*;

@Service
public class NotificationDeliveryService {
    private final SqlStore db;
    private final RestClient http;
    private final String smsUrl;
    private final String smsToken;
    private final String wechatAppId;
    private final String wechatAppSecret;
    private final String wechatTemplateId;
    private final String titleField;
    private final String contentField;
    private final String timeField;
    private final AtomicReference<Token> cachedToken = new AtomicReference<>();

    public NotificationDeliveryService(SqlStore db, RestClient.Builder http,
            @Value("${notifications.sms.url:}") String smsUrl,
            @Value("${notifications.sms.token:}") String smsToken,
            @Value("${notifications.wechat.app-id:}") String wechatAppId,
            @Value("${notifications.wechat.app-secret:}") String wechatAppSecret,
            @Value("${notifications.wechat.template-id:}") String wechatTemplateId,
            @Value("${notifications.wechat.title-field:thing1}") String titleField,
            @Value("${notifications.wechat.content-field:thing2}") String contentField,
            @Value("${notifications.wechat.time-field:time3}") String timeField) {
        this.db = db;
        this.http = http.build();
        this.smsUrl = smsUrl;
        this.smsToken = smsToken;
        this.wechatAppId = wechatAppId;
        this.wechatAppSecret = wechatAppSecret;
        this.wechatTemplateId = wechatTemplateId;
        this.titleField = titleField;
        this.contentField = contentField;
        this.timeField = timeField;
    }

    public Map<String, Object> preferences(CurrentUser user) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("phoneAvailable", hasPhone(user.id()));
        result.put("smsConfigured", smsConfigured());
        result.put("smsEnabled", enabled(user.id(), "SMS"));
        result.put("wechatConfigured", wechatConfigured());
        result.put("wechatBound", db.count("SELECT COUNT(*) FROM user_notification_binding WHERE user_id=? AND channel='WECHAT_SUBSCRIBE' AND enabled=1", user.id()) > 0);
        result.put("wechatEnabled", enabled(user.id(), "WECHAT_SUBSCRIBE"));
        result.put("wechatTemplateId", wechatTemplateId);
        result.put("wechatAuthorizedCount", wechatTemplateId == null || wechatTemplateId.isBlank() ? 0 : db.count("SELECT COALESCE(SUM(remaining_count),0) FROM user_notification_subscription_quota WHERE user_id=? AND template_id=?", user.id(), wechatTemplateId));
        return result;
    }

    public void savePreferences(CurrentUser user, Map<String, Object> body) {
        if (body.containsKey("smsEnabled")) {
            boolean enabled = flag(body, "smsEnabled");
            BizException.require(!enabled || (smsConfigured() && hasPhone(user.id())), "短信通知需要已配置短信通道并填写联系电话");
            savePreference(user.id(), "SMS", enabled);
        }
        if (body.containsKey("wechatEnabled")) {
            boolean enabled = flag(body, "wechatEnabled");
            BizException.require(!enabled || (wechatConfigured() && preferences(user).get("wechatBound").equals(true)), "微信通知需要先绑定微信并配置订阅模板");
            savePreference(user.id(), "WECHAT_SUBSCRIBE", enabled);
        }
    }

    @org.springframework.transaction.annotation.Transactional
    public void authorizeWechat(CurrentUser user, String code) {
        BizException.require(wechatConfigured(), "微信订阅通知尚未配置");
        BizException.require(code != null && !code.isBlank(), "微信登录凭据无效");
        Map<?, ?> result = http.get().uri(uri -> uri.scheme("https").host("api.weixin.qq.com")
                .path("/sns/jscode2session").queryParam("appid", wechatAppId)
                .queryParam("secret", wechatAppSecret).queryParam("js_code", code)
                .queryParam("grant_type", "authorization_code").build())
                .retrieve().body(Map.class);
        BizException.require(result != null && result.get("openid") != null && result.get("errcode") == null,
                "微信账号绑定失败，请重新授权");
        String openId = String.valueOf(result.get("openid"));
        db.update("INSERT INTO user_notification_binding(user_id,channel,external_id,enabled) VALUES(?,'WECHAT_SUBSCRIBE',?,1) ON DUPLICATE KEY UPDATE external_id=VALUES(external_id),enabled=1,updated_at=NOW()", user.id(), openId);
        db.update("INSERT INTO user_notification_subscription_quota(user_id,template_id,remaining_count) VALUES(?,?,1) ON DUPLICATE KEY UPDATE remaining_count=remaining_count+1,updated_at=NOW()", user.id(), wechatTemplateId);
        savePreference(user.id(), "WECHAT_SUBSCRIBE", true);
    }

    public void enqueue(long messageId, Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) return;
        for (long userId : new HashSet<>(userIds)) {
            for (var preference : db.rows("SELECT channel FROM user_notification_preference WHERE user_id=? AND enabled=1", userId)) {
                String channel = String.valueOf(preference.get("channel"));
                if (channel.equals("SMS") && smsConfigured() && hasPhone(userId)) {
                    db.update("INSERT IGNORE INTO notification_delivery(message_id,user_id,channel) VALUES(?,?,'SMS')", messageId, userId);
                } else if (channel.equals("WECHAT_SUBSCRIBE") && wechatConfigured()
                        && db.count("SELECT COUNT(*) FROM user_notification_binding WHERE user_id=? AND channel='WECHAT_SUBSCRIBE' AND enabled=1", userId) > 0) {
                    int reserved = db.update("UPDATE user_notification_subscription_quota SET remaining_count=remaining_count-1 WHERE user_id=? AND template_id=? AND remaining_count>0", userId, wechatTemplateId);
                    if (reserved > 0 && db.update("INSERT IGNORE INTO notification_delivery(message_id,user_id,channel) VALUES(?,?,'WECHAT_SUBSCRIBE')", messageId, userId) == 0) {
                        db.update("UPDATE user_notification_subscription_quota SET remaining_count=remaining_count+1 WHERE user_id=? AND template_id=?", userId, wechatTemplateId);
                    }
                }
            }
        }
    }

    public void deliverPending() {
        var pending = db.rows("SELECT delivery_id FROM notification_delivery WHERE ((delivery_status='PENDING') OR (delivery_status='FAILED' AND attempt_count<5) OR (delivery_status='SENDING' AND next_attempt_at<=NOW())) AND next_attempt_at<=NOW() ORDER BY delivery_id LIMIT 20");
        for (var item : pending) {
            long id = id(item.get("delivery_id"));
            if (db.update("UPDATE notification_delivery SET delivery_status='SENDING',attempt_count=attempt_count+1,next_attempt_at=DATE_ADD(NOW(),INTERVAL 10 MINUTE) WHERE delivery_id=? AND next_attempt_at<=NOW() AND delivery_status IN ('PENDING','FAILED','SENDING')", id) == 0) continue;
            Map<String, Object> delivery = db.one("SELECT d.*,m.title,m.content,m.created_at message_created_at,u.phone,b.external_id wechat_open_id FROM notification_delivery d JOIN site_message m ON m.message_id=d.message_id JOIN v_user_identity u ON u.user_id=d.user_id LEFT JOIN user_notification_binding b ON b.user_id=d.user_id AND b.channel='WECHAT_SUBSCRIBE' AND b.enabled=1 WHERE d.delivery_id=?", id);
            try {
                if ("SMS".equals(delivery.get("channel"))) sendSms(delivery);
                else sendWechat(delivery);
                db.update("UPDATE notification_delivery SET delivery_status='SENT',provider_message_id=?,last_error=NULL,delivered_at=NOW() WHERE delivery_id=? AND delivery_status='SENDING'", "accepted", id);
            } catch (Exception error) {
                int attempts = (int) id(delivery.get("attempt_count"));
                int retryMinutes = Math.min(60, 1 << Math.min(5, attempts));
                String detail = Objects.toString(error.getMessage(), error.getClass().getSimpleName());
                if (detail.length() > 1000) detail = detail.substring(0, 1000);
                db.update("UPDATE notification_delivery SET delivery_status='FAILED',last_error=?,next_attempt_at=DATE_ADD(NOW(),INTERVAL ? MINUTE) WHERE delivery_id=? AND delivery_status='SENDING'", detail, retryMinutes, id);
            }
        }
    }

    private void sendSms(Map<String, Object> delivery) {
        String phone = Objects.toString(delivery.get("phone"), "").trim();
        BizException.require(!phone.isBlank(), "账号未填写联系电话");
        var request = http.post().uri(smsUrl).header("Content-Type", "application/json");
        if (!smsToken.isBlank()) request = request.header("Authorization", "Bearer " + smsToken);
        request.body(Map.of("phone", phone, "title", delivery.get("title"), "content", delivery.get("content"), "messageId", delivery.get("message_id")) ).retrieve().toBodilessEntity();
    }

    private void sendWechat(Map<String, Object> delivery) throws Exception {
        BizException.require(delivery.get("wechat_open_id") != null, "微信账号未绑定");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put(titleField, Map.of("value", truncate(Objects.toString(delivery.get("title"), "通知"), 20)));
        data.put(contentField, Map.of("value", truncate(Objects.toString(delivery.get("content"), ""), 20)));
        Object created = delivery.get("message_created_at");
        String sentAt = created instanceof java.sql.Timestamp timestamp
                ? timestamp.toLocalDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                : Objects.toString(created, "").replace('T', ' ');
        data.put(timeField, Map.of("value", sentAt));
        Map<String, Object> body = Map.of("touser", delivery.get("wechat_open_id"), "template_id", wechatTemplateId, "data", data);
        Map<?, ?> result = http.post().uri("https://api.weixin.qq.com/cgi-bin/message/subscribe/send?access_token=" + accessToken())
                .body(body).retrieve().body(Map.class);
        BizException.require(result != null && (result.get("errcode") == null || id(result.get("errcode")) == 0),
                "微信订阅消息被拒绝或发送失败：" + (result == null ? "无返回结果" : result.get("errmsg")));
    }

    private String accessToken() {
        Token current = cachedToken.get();
        if (current != null && current.expiresAt().isAfter(LocalDateTime.now().plusMinutes(1))) return current.value();
        Map<?, ?> response = http.get().uri(uri -> uri.scheme("https").host("api.weixin.qq.com")
                .path("/cgi-bin/token").queryParam("grant_type", "client_credential")
                .queryParam("appid", wechatAppId).queryParam("secret", wechatAppSecret).build())
                .retrieve().body(Map.class);
        BizException.require(response != null && response.get("access_token") != null, "获取微信接口凭据失败");
        Token token = new Token(String.valueOf(response.get("access_token")), LocalDateTime.now().plusSeconds(id(response.get("expires_in"))));
        cachedToken.set(token);
        return token.value();
    }

    private void savePreference(long userId, String channel, boolean enabled) {
        db.update("INSERT INTO user_notification_preference(user_id,channel,enabled) VALUES(?,?,?) ON DUPLICATE KEY UPDATE enabled=VALUES(enabled),updated_at=NOW()", userId, channel, enabled ? 1 : 0);
        if (!enabled) db.update("UPDATE notification_delivery SET delivery_status='SKIPPED',last_error='用户关闭该通知渠道' WHERE user_id=? AND channel=? AND delivery_status IN ('PENDING','FAILED')", userId, channel);
    }

    private boolean enabled(long userId, String channel) {
        return db.count("SELECT COUNT(*) FROM user_notification_preference WHERE user_id=? AND channel=? AND enabled=1", userId, channel) > 0;
    }

    private boolean hasPhone(long userId) {
        return db.count("SELECT COUNT(*) FROM v_user_identity WHERE user_id=? AND enabled=1 AND phone IS NOT NULL AND TRIM(phone)<>''", userId) > 0;
    }

    private boolean smsConfigured() { return smsUrl != null && !smsUrl.isBlank(); }
    private boolean wechatConfigured() { return !blank(wechatAppId) && !blank(wechatAppSecret) && !blank(wechatTemplateId); }
    private String truncate(String value, int length) { return value.length() <= length ? value : value.substring(0, length); }
    private boolean blank(String value) { return value == null || value.isBlank(); }
    private record Token(String value, LocalDateTime expiresAt) {}
}
