package com.cba.sdae.controller.rest;

import com.cba.sdae.dto.EsteiraRequestDTO;
import com.cba.sdae.model.Esteira;
import com.cba.sdae.service.EsteiraService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/esteiras")
public class EsteiraRestController {

    private final EsteiraService esteiraService;

    public EsteiraRestController(EsteiraService esteiraService) {
        this.esteiraService = esteiraService;
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public List<Esteira> listar() { return esteiraService.listarTodas(); }

    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Esteira> buscarPorId(@PathVariable Long id) {
        return esteiraService.buscarPorId(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ENGENHEIRO', 'ADMINISTRADOR')")
    public ResponseEntity<Esteira> criar(@Valid @RequestBody EsteiraRequestDTO dto) {
        Esteira esteira = new Esteira(
                dto.getNome(),
                dto.getLocalizacao(),
                dto.getAtiva() != null ? dto.getAtiva() : true
        );
        if (dto.getLdrThreshold()          != null) esteira.setLdrThreshold(dto.getLdrThreshold());
        if (dto.getStopTimeoutSeconds()    != null) esteira.setStopTimeoutSeconds(dto.getStopTimeoutSeconds());
        if (dto.getOfflineTimeoutSeconds() != null) esteira.setOfflineTimeoutSeconds(dto.getOfflineTimeoutSeconds());
        if (dto.getMinimumPulses()         != null) esteira.setMinimumPulses(dto.getMinimumPulses());
        if (dto.getSampleIntervalMs()      != null) esteira.setSampleIntervalMs(dto.getSampleIntervalMs());
        return ResponseEntity.status(HttpStatus.CREATED).body(esteiraService.salvar(esteira));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('ENGENHEIRO', 'ADMINISTRADOR')")
    public ResponseEntity<Esteira> atualizar(@PathVariable Long id, @Valid @RequestBody EsteiraRequestDTO dto) {
        return esteiraService.buscarPorId(id).map(e -> {
            if (dto.getNome()                  != null) e.setNome(dto.getNome());
            if (dto.getLocalizacao()           != null) e.setLocalizacao(dto.getLocalizacao());
            if (dto.getAtiva()                 != null) e.setAtiva(dto.getAtiva());
            if (dto.getLdrThreshold()          != null) e.setLdrThreshold(dto.getLdrThreshold());
            if (dto.getStopTimeoutSeconds()    != null) e.setStopTimeoutSeconds(dto.getStopTimeoutSeconds());
            if (dto.getOfflineTimeoutSeconds() != null) e.setOfflineTimeoutSeconds(dto.getOfflineTimeoutSeconds());
            if (dto.getMinimumPulses()         != null) e.setMinimumPulses(dto.getMinimumPulses());
            if (dto.getSampleIntervalMs()      != null) e.setSampleIntervalMs(dto.getSampleIntervalMs());
            return ResponseEntity.ok(esteiraService.salvar(e));
        }).orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/manutencao")
    @PreAuthorize("hasAnyRole('ENGENHEIRO', 'ADMINISTRADOR')")
    public ResponseEntity<?> alternarManutencao(@PathVariable Long id,
                                                @RequestBody(required = false) Map<String, Object> body) {
        boolean entrar = true;
        String motivo = "Solicitado pelo operador";
        if (body != null) {
            Object entrarObj = body.get("entrar");
            if (entrarObj != null) {
                entrar = Boolean.parseBoolean(entrarObj.toString());
            }
            Object motivoObj = body.get("motivo");
            if (motivoObj != null && !motivoObj.toString().isBlank()) {
                motivo = motivoObj.toString();
            }
        }
        try {
            Esteira atualizada = esteiraService.alternarManutencao(id, entrar, motivo);
            return ResponseEntity.ok(Map.of(
                    "sucesso", true,
                    "esteiraId", atualizada.getId(),
                    "novoEstado", atualizada.getEstado().name(),
                    "emManutencao", entrar
            ));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAnyRole('ENGENHEIRO', 'ADMINISTRADOR')")
    public ResponseEntity<Esteira> alterarStatus(@PathVariable Long id,
                                                 @RequestBody Map<String, String> body) {
        return esteiraService.buscarPorId(id).map(e -> {
            e.setAtiva("ATIVA".equalsIgnoreCase(body.getOrDefault("status", "")));
            return ResponseEntity.ok(esteiraService.salvar(e));
        }).orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('ENGENHEIRO', 'ADMINISTRADOR')")
    public ResponseEntity<Void> deletar(@PathVariable Long id) {
        if (esteiraService.buscarPorId(id).isEmpty()) return ResponseEntity.notFound().build();
        esteiraService.deletar(id);
        return ResponseEntity.noContent().build();
    }
}