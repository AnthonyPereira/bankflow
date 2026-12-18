package com.bankflow.notification.api.notification;

import com.bankflow.notification.api.notification.dto.NotificationResponse;
import com.bankflow.notification.api.notification.dto.UnreadCountResponse;
import com.bankflow.notification.api.notification.exception.InvalidSubjectException;
import com.bankflow.notification.api.page.PageResponse;
import com.bankflow.notification.application.notification.NotificationQueryService;
import com.bankflow.notification.domain.notification.AdminInbox;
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

/**
 * Notifications de la boîte de réception du lecteur connecté : client ou administrateur. Un
 * administrateur lit la boîte commune, ou la boîte de démonstration si son jeton porte {@code demo
 * = true}.
 */
@RestController
@RequestMapping("/notifications")
@PreAuthorize("hasAnyAuthority('ROLE_CLIENT','ROLE_ADMIN')")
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
                service.list(readerKey(jwt), page, size), NotificationResponse::from);
    }

    @GetMapping("/unread-count")
    UnreadCountResponse countUnread(@AuthenticationPrincipal Jwt jwt) {
        return new UnreadCountResponse(service.countUnread(readerKey(jwt)));
    }

    @PatchMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void markRead(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        service.markRead(readerKey(jwt), id);
    }

    @PostMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void markAllRead(@AuthenticationPrincipal Jwt jwt) {
        service.markAllRead(readerKey(jwt));
    }

    /** Flux temps réel ; fermé à l'expiration du jeton, le lecteur se reconnecte avec un neuf. */
    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<SseEmitter> openStream(@AuthenticationPrincipal Jwt jwt) {
        var emitter = streams.open(readerKey(jwt), jwt.getExpiresAt());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noCache())
                .header("X-Accel-Buffering", "no")
                .body(emitter);
    }

    /**
     * Clé de lecture du jeton : l'identifiant du client, ou la boîte de réception de
     * l'administrateur (commune, ou de démonstration si le jeton porte {@code demo = true}).
     */
    private static UUID readerKey(Jwt jwt) {
        if ("ROLE_ADMIN".equals(jwt.getClaimAsString("role"))) {
            return Boolean.TRUE.equals(jwt.getClaimAsBoolean("demo"))
                    ? AdminInbox.DEMO
                    : AdminInbox.ALL;
        }
        try {
            return UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new InvalidSubjectException();
        }
    }
}
