package de.spraener.prjxp.mcp;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.file.Path;

/**
 * Serves the prebuilt Angular UI from an external directory when the hub runs as a
 * standalone distribution ({@code --prjxp.ui.dist-dir=<dir>}). The Docker stack keeps
 * its nginx frontend, so this bean is inactive unless the property is set.
 */
@Configuration
@ConditionalOnProperty(name = "prjxp.ui.dist-dir")
public class DistUiConfig implements WebMvcConfigurer {
    private final String resourceLocation;

    public DistUiConfig(@Value("${prjxp.ui.dist-dir}") String distDir) {
        String location = Path.of(distDir).toAbsolutePath().normalize().toUri().toString();
        this.resourceLocation = location.endsWith("/") ? location : location + "/";
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/prjxp/**").addResourceLocations(resourceLocation);
    }
}
