package de.spraener.prjxp.mcp.hub;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lifecycle operations on the hub process itself. Used by the setup wizard: after
 * saving, the values are not active until the process runs with the new configuration.
 */
@RestController
@RequestMapping("/api/hub")
@ConditionalOnProperty(name = "prjxp.hub.enabled", havingValue = "true")
public class HubLifecycleController {
    private final HubRestartService restart;

    public HubLifecycleController(HubRestartService restart) {
        this.restart = restart;
    }

    /**
     * Answers 202 before the process shuts down, so the caller can start polling
     * {@code /api/setup/status} for the restarted instance. Idempotent: a second call
     * while a restart is pending is accepted and ignored.
     */
    @PostMapping("/restart")
    public ResponseEntity<Void> restart() {
        restart.restart();
        return ResponseEntity.accepted().build();
    }
}
