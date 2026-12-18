package de.spraener.prjxp.mcp.rest;

import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackRegistry;
import de.spraener.prjxp.mcp.BuildInfoProvider;
import de.spraener.prjxp.mcp.QueryStats;
import de.spraener.prjxp.mcp.SystemHealth;
import de.spraener.prjxp.mcp.SystemVersion;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.File;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

@RestController
@RequestMapping("/api/system")
@ConditionalOnProperty(name = "prjxp.hub.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SystemHealthController {

    private final QueryStatsCollector queryStatsCollector;
    private final LanguagePackRegistry languagePacks;
    private final BuildInfoProvider buildInfoProvider;

    @GetMapping("/health")
    public SystemHealth getSystemHealth() {
        Runtime runtime = Runtime.getRuntime();
        long totalMemory = runtime.totalMemory();
        long freeMemory = runtime.freeMemory();

        File rootDir = new File(System.getProperty("user.dir"));
        long freeDiskSpace = rootDir.getFreeSpace();
        long totalDiskSpace = rootDir.getTotalSpace();

        // CPU usage: simplified approximation (0.5 as placeholder)
        double cpuUsage = 0.5;

        return new SystemHealth(
            cpuUsage,
            totalMemory,
            totalMemory - freeMemory,
            freeDiskSpace,
            totalDiskSpace,
            0 // TODO: track active connections via Servlet filter
        );
    }

    /** Hub build version and build timestamp for the UI's connected indicator. */
    @GetMapping("/version")
    public SystemVersion getVersion() {
        return buildInfoProvider.version();
    }

    @GetMapping("/query-stats")
    public QueryStats getQueryStats() {
        return queryStatsCollector.getStats();
    }

    /**
     * All resolved language packs, grouped by language. Built-in packs are Spring beans
     * (e.g. Java is split into a chunker and a retriever half); external packs come from
     * plugin JARs in {@code ./language-packs}. The dashboard uses this to show what the
     * hub can actually chunk and retrieve.
     */
    @GetMapping("/language-packs")
    public java.util.List<LanguagePackInfo> getLanguagePacks() {
        Map<String, LanguagePackInfo> byLanguage = new TreeMap<>();
        for (LanguagePack pack : languagePacks.all()) {
            String key = pack.language().toLowerCase(Locale.ROOT);
            boolean external = languagePacks.pluginLanguages().contains(key);
            byLanguage.merge(key,
                    new LanguagePackInfo(pack.language(), pack.mimeType(), pack.prose(), external),
                    (a, b) -> new LanguagePackInfo(a.language(), a.mimeType(),
                            a.prose() || b.prose(), a.external() || b.external()));
        }
        return new ArrayList<>(byLanguage.values());
    }
}
