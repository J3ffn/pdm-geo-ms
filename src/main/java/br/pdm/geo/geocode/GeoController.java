package br.pdm.geo.geocode;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Geocodificacao publica: {@code GET /geo/cep/{cep}}, {@code GET /geo/search?q=}, {@code GET /geo/reverse?lat&lng}.
 * Servido em {@code /geo} e em {@code /api/v1/geo}. Parametros chegam como texto e sao validados no servico (422).
 */
@RestController
@RequestMapping({"/geo", "/api/v1/geo"})
class GeoController {

    private final GeocodeService service;

    GeoController(GeocodeService service) {
        this.service = service;
    }

    @GetMapping("/cep/{cep}")
    ResponseEntity<GeocodeService.CepResponse> cep(@PathVariable String cep) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.cep(cep));
    }

    @GetMapping("/search")
    ResponseEntity<List<GeocodeService.SearchResult>> search(@RequestParam(required = false) String q) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.search(q));
    }

    @GetMapping("/reverse")
    ResponseEntity<GeocodeService.ReverseResponse> reverse(@RequestParam(required = false) String lat,
                                                           @RequestParam(required = false) String lng) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.reverse(lat, lng));
    }
}
