package com.cba.sdae.controller.rest;

import com.cba.sdae.model.EventoEsteira;
import com.cba.sdae.service.EsteiraService;
import com.cba.sdae.service.EventoEsteiraService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * API REST para consulta do histórico de eventos operacionais das esteiras
 * (START, STOP, OFFLINE, ONLINE, HIGH_VIBRATION, MPU_FAULT, LASER_LOST, MAINTENANCE).
 */
@RestController
@RequestMapping("/api/eventos")
@PreAuthorize("isAuthenticated()")
public class EventoRestController {

    private final EventoEsteiraService eventoService;
    private final EsteiraService esteiraService;

    public EventoRestController(EventoEsteiraService eventoService,
                                EsteiraService esteiraService) {
        this.eventoService = eventoService;
        this.esteiraService = esteiraService;
    }

    @GetMapping
    public List<EventoEsteira> listar(@RequestParam(defaultValue = "0") int pagina,
                                      @RequestParam(defaultValue = "30") int qtd) {
        return eventoService.listarMaisRecentes(pagina, qtd);
    }

    @GetMapping("/esteira/{esteiraId}")
    public ResponseEntity<List<EventoEsteira>> porEsteira(@PathVariable Long esteiraId,
                                                          @RequestParam(defaultValue = "0") int pagina,
                                                          @RequestParam(defaultValue = "30") int qtd) {
        if (esteiraService.buscarPorId(esteiraId).isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(eventoService.listarPorEsteira(esteiraId, pagina, qtd));
    }
}
