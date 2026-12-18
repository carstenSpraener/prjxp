package de.spraener.prjxp.mcp.hub;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HubLifecycleControllerTest {

    @Test
    void acceptsTheRestartBeforeTheProcessShutsDown() throws Exception {
        CountDownLatch shutdown = new CountDownLatch(1);
        HubRestartService service = new HubRestartService(shutdown::countDown);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new HubLifecycleController(service)).build();

        mvc.perform(post("/api/hub/restart")).andExpect(status().isAccepted());

        assertThat(shutdown.await(5, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void restartsOnlyOnceEvenWhenCalledTwice() throws Exception {
        AtomicInteger shutdowns = new AtomicInteger();
        CountDownLatch shutdown = new CountDownLatch(1);
        HubRestartService service = new HubRestartService(() -> {
            shutdowns.incrementAndGet();
            shutdown.countDown();
        });

        assertThat(service.restart(0)).isTrue();
        assertThat(service.restart(0)).isFalse();

        assertThat(shutdown.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(shutdowns).hasValue(1);
    }
}
