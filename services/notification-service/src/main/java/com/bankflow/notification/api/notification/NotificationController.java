package com.bankflow.notification.api.notification;

import com.bankflow.notification.api.notification.dto.NotificationResponse;
import com.bankflow.notification.api.notification.dto.UnreadCountResponse;
import com.bankflow.notification.api.page.PageResponse;
import com.bankflow.notification.application.notification.NotificationQueryService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Notifications du client connecté : un administrateur n'a pas de fiche client. */
@RestController
@RequestMapping("/notifications")
@PreAuthorize("hasAuthority('ROLE_CLIENT')")
class NotificationController {

    private final NotificationQueryService service;
    private final NotificationStreams streams;

    NotificationController(NotificationQueryService service, NotificationStreams streams) {
        this.service = service;
        this.streams = streams;
    }

    @GetMapping
    PageResponse<NotificationResponse> listNotifications(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0")
                    @Min(value = 0, message = "La page doit être positive.")
                    int page,
            @RequestParam(defaultValue = "20")
                    @Min(value = 1, message = "La taille doit être comprise entre 1 et 50.")
                    @Max(value = 50, message = "La taille doit être comprise entre 1 et 50.")
                    int size) {
        return PageResponse.createFrom(
                service.list(userId(jwt), page, size), NotificationResponse::from);
    }

    @GetMapping("/unread-count")
    UnreadCountResponse countUnread(@AuthenticationPrincipal Jwt jwt) {
        return new UnreadCountResponse(service.countUnread(userId(jwt)));
    }

    @PatchMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void markRead(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        service.markRead(userId(jwt), id);
    }

    @PostMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void markAllRead(@AuthenticationPrincipal Jwt jwt) {
        service.markAllRead(userId(jwt));
    }

    /** Flux temps réel ; fermé à l'expiration du jeton, le client se reconnecte avec un neuf. */
    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<SseEmitter> openStream(@AuthenticationPrincipal Jwt jwt) {
        var emitter = streams.open(userId(jwt), jwt.getExpiresAt());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noCache())
                .header("X-Accel-Buffering", "no")
                .body(emitter);
    }

    private static UUID userId(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
