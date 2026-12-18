package de.spraener.prjxp.mcp;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;

class DistUiControllerTest {
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new DistUiController()).build();

    @Test
    void forwardsTheShellAndSpaRoutesToIndex() throws Exception {
        mvc.perform(get("/prjxp")).andExpect(forwardedUrl("/prjxp/index.html"));
        mvc.perform(get("/prjxp/")).andExpect(forwardedUrl("/prjxp/index.html"));
        mvc.perform(get("/prjxp/dashboard")).andExpect(forwardedUrl("/prjxp/index.html"));
        mvc.perform(get("/prjxp/setup")).andExpect(forwardedUrl("/prjxp/index.html"));
    }
}
