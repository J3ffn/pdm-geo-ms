package br.pdm.geo.shared;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.http.HttpClient;
import java.time.Duration;

/** Cliente HTTP de saida (ViaCEP, Nominatim, JWKS): timeout de conexao aqui; timeout de resposta por requisicao. */
@Configuration
public class HttpConfig {

    @Bean
    HttpClient outboundHttpClient(@Value("${pdm.geo.http.connect-timeout:2s}") Duration connectTimeout) {
        return HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }
}
