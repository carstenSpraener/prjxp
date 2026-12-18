package de.spraener.prjxp.mcp.hub;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Restarts the hub process so values written by the setup wizard become active.
 *
 * <p>{@code PrjXPConfig} is bound once at startup and the global {@code EmbeddingModel}
 * bean is built from it, so a setup change can only take effect in a fresh process.
 * This service turns "restart required" into an operation: the HTTP answer is returned
 * first, the shut-down happens shortly after, so the caller sees its response. In a
 * container the compose restart policy brings the hub back; for a bare
 * {@code java -jar} the caller has to relaunch the process.
 */
@Service
@ConditionalOnProperty(name = "prjxp.hub.enabled", havingValue = "true")
public class HubRestartService {
    /** Delay so the pending HTTP response is flushed before the context closes. */
    static final long DEFAULT_DELAY_MILLIS = 750;

    private static final Logger log = LoggerFactory.getLogger(HubRestartService.class);

    private final Runnable shutdown;
    private final AtomicBoolean scheduled = new AtomicBoolean();

    @Autowired
    public HubRestartService(ConfigurableApplicationContext context) {
        this(() -> System.exit(SpringApplication.exit(context, () -> 0)));
    }

    HubRestartService(Runnable shutdown) {
        this.shutdown = shutdown;
    }

    /**
     * Schedules a single restart. Repeated calls while one is pending are ignored, so a
     * double click cannot shut down twice.
     *
     * @return {@code true} when this call scheduled the restart
     */
    public boolean restart() {
        return restart(DEFAULT_DELAY_MILLIS);
    }

    boolean restart(long delayMillis) {
        if (!scheduled.compareAndSet(false, true)) {
            return false;
        }
        Thread thread = new Thread(() -> {
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            log.info("Restarting the hub to activate the saved configuration");
            shutdown.run();
        }, "prjxp-hub-restart");
        thread.setDaemon(false);
        thread.start();
        return true;
    }
}
