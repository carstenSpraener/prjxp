package de.spraener.prjxp.chuno.docs.config;

import de.spraener.prjxp.chuno.docs.model.DocArtifaktType;
import de.spraener.prjxp.common.util.SpringContextSupplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.context.ApplicationContext;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit-Tests für die Fehlerpfade von {@link ConversionRoutesConfig}.
 *
 * Der erfolgreiche Pfad (Route gefunden, Beans aufgelöst) ist bereits in
 * {@link ConversionRoutesConfigTest} (@SpringBootTest) abgedeckt.
 * Hier werden die Exception-Zweige mit Mocks deterministisch getestet,
 * ohne Spring-Kontext.
 */
class ConversionRoutesConfigUnitTest {

    private ConversionRoutesConfig configWith(SpringContextSupplier supplier) {
        return new ConversionRoutesConfig(supplier);
    }

    @Test
    void throwsWhenApplicationContextIsNull() {
        SpringContextSupplier supplier = mock(SpringContextSupplier.class);
        when(supplier.getContext()).thenReturn(null);
        ConversionRoutesConfig uut = configWith(supplier);

        assertThatThrownBy(() -> uut.findPredefinedRouteAgents(DocArtifaktType.PDF, DocArtifaktType.MARK_DOWN))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ApplicationContext");
    }

    @Test
    void throwsWhenBeanIsNotAConversionAgent() {
        SpringContextSupplier supplier = mock(SpringContextSupplier.class);
        ApplicationContext ctx = mock(ApplicationContext.class);
        when(supplier.getContext()).thenReturn(ctx);
        when(ctx.getBean("notAnAgent")).thenReturn("just a string");

        ConversionRoutesConfig uut = configWith(supplier);
        uut.setPredefinedRoutes(List.of(
                new ConversionRoute("r1", "PDF", "MARK_DOWN", List.of("notAnAgent"))));

        assertThatThrownBy(() -> uut.findPredefinedRouteAgents(DocArtifaktType.PDF, DocArtifaktType.MARK_DOWN))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("notAnAgent")
                .hasMessageContaining("not a DocConversionAgent");
    }

    @Test
    void throwsWhenBeanNotFoundInContext() {
        SpringContextSupplier supplier = mock(SpringContextSupplier.class);
        ApplicationContext ctx = mock(ApplicationContext.class);
        when(supplier.getContext()).thenReturn(ctx);
        when(ctx.getBean("missingBean")).thenThrow(new NoSuchBeanDefinitionException("missingBean"));

        ConversionRoutesConfig uut = configWith(supplier);
        uut.setPredefinedRoutes(List.of(
                new ConversionRoute("r1", "PDF", "MARK_DOWN", List.of("missingBean"))));

        assertThatThrownBy(() -> uut.findPredefinedRouteAgents(DocArtifaktType.PDF, DocArtifaktType.MARK_DOWN))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("missingBean")
                .hasMessageContaining("not found")
                .hasCauseInstanceOf(NoSuchBeanDefinitionException.class);
    }
}
