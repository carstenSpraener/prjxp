package de.spraener.prjxp.mcp;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * SPA fallback for the standalone distribution: Angular routes such as
 * {@code /prjxp/dashboard} are served by {@code index.html}. Files (paths containing a
 * dot) are handled by {@link DistUiConfig}'s resource handler instead.
 */
@Controller
@ConditionalOnProperty(name = "prjxp.ui.dist-dir")
public class DistUiController {
    @GetMapping({"/prjxp", "/prjxp/", "/prjxp/{route:[^\\.]*}"})
    public String index() {
        return "forward:/prjxp/index.html";
    }
}
