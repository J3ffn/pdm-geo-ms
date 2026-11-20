package br.pdm.geo;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Segredos sem valor padrao (falha rapido na subida se a variavel faltar) e saidas configuraveis por ambiente. */
class ConfigTest {

    private Object prop(String name) throws Exception {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("app", new ClassPathResource("application.yml"));
        return sources.get(0).getProperty(name);
    }

    @Test
    void dbPasswordHasNoDefault() throws Exception {
        assertThat(String.valueOf(prop("spring.datasource.password"))).isEqualTo("${PDM_GEO_DB_PASSWORD}");
    }

    @Test
    void upstreamsAndJwksAreConfigurableAndPortIs8082() throws Exception {
        assertThat(String.valueOf(prop("pdm.geo.viacep.base-url"))).startsWith("${PDM_VIACEP_BASE_URL:");
        assertThat(String.valueOf(prop("pdm.geo.nominatim.base-url"))).startsWith("${PDM_NOMINATIM_BASE_URL:");
        assertThat(String.valueOf(prop("pdm.geo.jwt.jwks-url"))).startsWith("${PDM_JWKS_URL:");
        assertThat(String.valueOf(prop("server.port"))).isEqualTo("${PORT:8082}");
    }
}
