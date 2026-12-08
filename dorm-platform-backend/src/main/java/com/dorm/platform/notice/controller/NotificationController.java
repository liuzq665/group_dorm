package com.dorm.platform.notice.controller;

import com.dorm.platform.common.ApiResponse;
import com.dorm.platform.common.Input;
import com.dorm.platform.security.CurrentUser;
import com.dorm.platform.notice.service.NotificationDeliveryService;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {
    private final NotificationDeliveryService delivery;

    public NotificationController(NotificationDeliveryService delivery) {
        this.delivery = delivery;
    }

    @GetMapping("/preferences")
    public ApiResponse<?> preferences(@RequestAttribute CurrentUser currentUser) {
        return ApiResponse.ok(delivery.preferences(currentUser));
    }

    @PutMapping("/preferences")
    public ApiResponse<?> savePreferences(@RequestAttribute CurrentUser currentUser, @RequestBody Map<String, Object> body) {
        delivery.savePreferences(currentUser, body);
        return ApiResponse.ok(delivery.preferences(currentUser));
    }

    @PostMapping("/wechat/authorize")
    public ApiResponse<?> authorizeWechat(@RequestAttribute CurrentUser currentUser, @RequestBody Map<String, Object> body) {
        delivery.authorizeWechat(currentUser, Input.text(body, "code"));
        return ApiResponse.ok(delivery.preferences(currentUser));
    }
}
