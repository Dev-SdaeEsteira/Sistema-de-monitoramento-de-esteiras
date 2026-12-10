package com.cba.sdae.controller.rest;

import com.cba.sdae.model.Alerta;
import com.cba.sdae.service.AlertaService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/alertas")
public class AlertaRestController {

    private final AlertaService alertaService;

    public AlertaRestController(AlertaService alertaService) {
        this.alertaService = alertaService;
    }

    // GET /api/alertas — retorna alertas paginados em JSON (mais recente primeiro)
    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public List<Alerta> listar(@RequestParam(defaultValue = "0") int pagina,
                               @RequestParam(defaultValue = "50") int tamanho) {
        return alertaService.listarPaginado(pagina, tamanho);
    }

    // GET /api/alertas/1 — retorna um alerta ou 404
    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Alerta> buscarPorId(@PathVariable Long id) {
        return alertaService.buscarPorId(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    // DELETE /api/alertas/1 — deleta um alerta
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('ENGENHEIRO', 'ADMINISTRADOR')")
    public ResponseEntity<Void> deletar(@PathVariable Long id) {
        if (alertaService.buscarPorId(id).isEmpty()) return ResponseEntity.notFound().build();
        alertaService.deletar(id);
        return ResponseEntity.noContent().build();
    }
}