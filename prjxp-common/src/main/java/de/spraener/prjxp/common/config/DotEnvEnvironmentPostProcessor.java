package de.spraener.prjxp.common.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Exposes the {@code .env} entries as an environment-variable property source.
 *
 * <p>{@link ConfigSecretResolver#importIntoSystemProperties()} only sets the raw key
 * ({@code PRJXP_EMBEDDING_API_BASE_URL}) as a system property. Spring does not map that
 * name onto {@code prjxp.embedding.apiBaseURL}, so a value that looks like configuration
 * was silently ignored — tibed kept using its classpath default endpoint and the
 * embedding server never saw a request.
 *
 * <p>Two sources are registered:
 * <ol>
 *   <li>A {@link SystemEnvironmentPropertySource} holding the raw keys, so
 *       {@code ${EMBEDDING_API_KEY}}-style placeholders and direct lookups keep working.</li>
 *   <li>A relaxed {@link MapPropertySource} with dotted names, because Spring's own
 *       environment mapping splits {@code PRJXP_EMBEDDING_API_BASE_URL} into
 *       {@code prjxp.embedding.api.base.url} — four elements instead of the field's
 *       {@code apibaseurl}. The binder accepts any segmentation ({@code apibaseurl},
 *       {@code api-base-url}, …), so every plausible grouping is offered and the
 *       most predictable (fully dotted) one wins on conflicts.</li>
 * </ol>
 *
 * <p>Both sources are inserted directly below the real {@code systemEnvironment}: an
 * actual OS environment variable still wins over {@code .env}, while {@code .env} wins
 * over configuration files — the precedence users expect.
 */
public class DotEnvEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /** Raw-key source; never {@code systemEnvironment}, that one belongs to the JVM. */
    public static final String PROPERTY_SOURCE_NAME = "prjxpDotEnv";
    /** Relaxed (dotted) source derived from the raw keys. */
    public static final String RELAXED_SOURCE_NAME = "prjxpDotEnvRelaxed";

    private static final String PREFIX = "PRJXP_";
    /** Above this many underscores the grouped variants explode; the dotted form is enough. */
    static final int MAX_GROUPING_SEGMENTS = 6;

    private static final Logger LOG = Logger.getLogger(DotEnvEnvironmentPostProcessor.class.getName());

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        try {
            // No-arg: derives the paths from user.dir and the system properties that
            // PrjXPCli.readDotEnv() has already resolved (including spring.config.*).
            ConfigFileLocator locator = new ConfigFileLocator();
            ConfigSecretResolver resolver = new ConfigSecretResolver(locator.getEnvFilePath());
            addDotEnvSource(environment, resolver.entries());
        } catch (Exception e) {
            // A broken .env must not prevent startup; the raw-error import already reports it.
            LOG.log(Level.FINE, "Could not expose .env as an environment property source", e);
        }
    }

    /** Inserts both sources below the real environment, above configuration files. Never throws. */
    static void addDotEnvSource(ConfigurableEnvironment environment, Map<String, String> entries) {
        if (environment == null || entries == null || entries.isEmpty()) {
            return;
        }
        Map<String, Object> raw = new LinkedHashMap<>();
        entries.forEach((key, value) -> {
            if (key != null && value != null) {
                raw.put(key, value);
            }
        });
        if (raw.isEmpty() || environment.getPropertySources().contains(PROPERTY_SOURCE_NAME)) {
            return;
        }
        insertBelowRealEnvironment(environment,
                new SystemEnvironmentPropertySource(PROPERTY_SOURCE_NAME, raw));

        Map<String, Object> relaxed = relaxedNames(entries);
        if (!relaxed.isEmpty() && !environment.getPropertySources().contains(RELAXED_SOURCE_NAME)) {
            insertBelowRealEnvironment(environment, new MapPropertySource(RELAXED_SOURCE_NAME, relaxed));
        }
    }

    private static void insertBelowRealEnvironment(ConfigurableEnvironment environment,
                                                   org.springframework.core.env.PropertySource<?> source) {
        if (environment.getPropertySources().contains(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME)) {
            environment.getPropertySources()
                    .addAfter(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, source);
        } else {
            environment.getPropertySources().addLast(source);
        }
    }

    /**
     * Dotted property names for every {@code PRJXP_*} key: {@code PRJXP_A_B_C} becomes
     * {@code prjxp.a.b.c}, plus the merged groupings ({@code prjxp.a.bc}, {@code prjxp.ab.c}, …)
     * so that multi-word field names such as {@code apiBaseURL} are reachable. The fully
     * dotted name is written first and never overwritten.
     */
    static Map<String, Object> relaxedNames(Map<String, String> entries) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (var entry : entries.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (key == null || value == null || !key.startsWith(PREFIX)) {
                continue;
            }
            String[] segments = key.substring(PREFIX.length()).split("_");
            if (segments.length == 0 || segments[0].isEmpty()) {
                continue;
            }
            List<String> names = variants(segments);
            for (String name : names) {
                result.putIfAbsent(name, value);
            }
        }
        return result;
    }

    private static List<String> variants(String[] segments) {
        List<String> dotted = List.of(String.join(".", lowerAll(segments)));
        List<String> name = new ArrayList<>();
        name.add("prjxp." + dotted.get(0));
        int boundaries = segments.length - 1;
        if (boundaries <= 0 || boundaries > MAX_GROUPING_SEGMENTS - 1) {
            return name;
        }
        for (int mask = 1; mask < (1 << boundaries); mask++) {
            StringBuilder builder = new StringBuilder("prjxp");
            StringBuilder group = new StringBuilder(segments[0]);
            for (int i = 1; i < segments.length; i++) {
                if ((mask & (1 << (i - 1))) == 0) {
                    builder.append('.').append(group);
                    group.setLength(0);
                }
                group.append(segments[i]);
            }
            builder.append('.').append(group);
            name.add(builder.toString().toLowerCase(Locale.ROOT));
        }
        return name;
    }

    private static String[] lowerAll(String[] segments) {
        String[] lower = new String[segments.length];
        for (int i = 0; i < segments.length; i++) {
            lower[i] = segments[i].toLowerCase(Locale.ROOT);
        }
        return lower;
    }

    @Override
    public int getOrder() {
        // Runs next to the other environment post-processors, before config-data binding.
        return Ordered.LOWEST_PRECEDENCE;
    }
}
