package br.pdm.geo.geocode;

/** ViaCEP/Nominatim fora do ar, lento, ocupado ou com resposta invalida. A mensagem nunca leva dado do usuario. */
class UpstreamUnavailableException extends RuntimeException {

    UpstreamUnavailableException(String message) {
        super(message, null, false, false);
    }
}
