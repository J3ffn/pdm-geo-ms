package br.pdm.geo.heatmap;

import org.springframework.http.HttpStatus;
import br.pdm.geo.security.JwtVerifier;
import br.pdm.geo.shared.GeoProblem;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;


/**
 * {@code GET /geo/heatmap/public?days=7|14|30} (contrato) e o alias {@code GET /geo/heatmap?res=8&days=}: publico,
 * so r8. {@code GET /geo/heatmap/staff?res=7|8|9&days=1..90}: JWT de servidor (AGENTE ou GESTOR).
 * Servido em {@code /geo} e em {@code /api/v1/geo} (caminho que o gateway repassa).
 */
@RestController
@RequestMapping({"/geo/heatmap", "/api/v1/geo/heatmap"})
class HeatmapController {

    private final HeatmapService service;
    private final JwtVerifier jwt;

    HeatmapController(HeatmapService service, JwtVerifier jwt) {
        this.service = service;
        this.jwt = jwt;
    }

    @GetMapping({"", "/public"})
    ResponseEntity<HeatmapResponse> publicHeatmap(@RequestParam(required = false) String res,
                                                  @RequestParam(required = false) String days) {
        if (res != null && parse(res) != HeatmapService.PUBLIC_RESOLUTION) {
            throw GeoProblem.invalid("O mapa público só existe na resolução 8.");
        }
        int d = days == null ? 7 : parse(days);
        if (!HeatmapService.PUBLIC_DAYS.contains(d)) {
            throw GeoProblem.invalid("O período deve ser de 7, 14 ou 30 dias.");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(service.publicCacheTtl()).cachePublic())
                .body(service.publicHeatmap(d));
    }

    @GetMapping("/staff")
    ResponseEntity<HeatmapResponse> staffHeatmap(HttpServletRequest request,
                                                 @RequestParam(required = false) String res,
                                                 @RequestParam(required = false) String days) {
        // antes de validar parametros: sem sessao => 401
        JwtVerifier.StaffPrincipal staff = jwt.requireStaff(request);
        if (staff.orgUnitId() == null || staff.orgUnitId().isBlank()) {
            throw new GeoProblem(HttpStatus.FORBIDDEN, "Sessão sem município: entre novamente.");
        }
        int r = res == null ? 8 : parse(res);
        if (!HeatmapService.STAFF_RESOLUTIONS.contains(r)) {
            throw GeoProblem.invalid("Resolução deve ser 7, 8 ou 9.");
        }
        int d = days == null ? 7 : parse(days);
        if (d < 1 || d > HeatmapService.STAFF_MAX_DAYS) {
            throw GeoProblem.invalid("O período deve ser de 1 a 90 dias.");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.staffHeatmap(r, d, staff.orgUnitId()));
    }

    private static int parse(String v) {
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
