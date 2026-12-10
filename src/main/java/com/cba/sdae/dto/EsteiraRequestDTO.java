package com.cba.sdae.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * DTO de entrada para criação e atualização de esteiras via API REST,
 * impedindo mass assignment em estado operacional, timestamps internos e soft-delete.
 */
public class EsteiraRequestDTO {

    @NotBlank(message = "Nome da esteira é obrigatório")
    @Size(min = 3, max = 100, message = "Nome deve ter entre 3 e 100 caracteres")
    private String nome;

    @NotBlank(message = "Localização é obrigatória")
    @Size(min = 3, max = 100, message = "Localização deve ter entre 3 e 100 caracteres")
    private String localizacao;

    private Boolean ativa;

    @Min(value = 0, message = "Threshold LDR deve ser >= 0")
    @Max(value = 4095, message = "Threshold LDR deve ser <= 4095")
    private Integer ldrThreshold;

    @Min(value = 1, message = "Timeout de parada deve ser >= 1 segundo")
    private Integer stopTimeoutSeconds;

    @Min(value = 1, message = "Timeout offline deve ser >= 1 segundo")
    private Integer offlineTimeoutSeconds;

    @Min(value = 1, message = "Mínimo de pulsos deve ser >= 1")
    private Integer minimumPulses;

    @Min(value = 10, message = "Intervalo de amostragem deve ser >= 10 ms")
    private Integer sampleIntervalMs;

    public String getNome() {
        return nome;
    }

    public void setNome(String nome) {
        this.nome = nome;
    }

    public String getLocalizacao() {
        return localizacao;
    }

    public void setLocalizacao(String localizacao) {
        this.localizacao = localizacao;
    }

    public Boolean getAtiva() {
        return ativa;
    }

    public void setAtiva(Boolean ativa) {
        this.ativa = ativa;
    }

    public Integer getLdrThreshold() {
        return ldrThreshold;
    }

    public void setLdrThreshold(Integer ldrThreshold) {
        this.ldrThreshold = ldrThreshold;
    }

    public Integer getStopTimeoutSeconds() {
        return stopTimeoutSeconds;
    }

    public void setStopTimeoutSeconds(Integer stopTimeoutSeconds) {
        this.stopTimeoutSeconds = stopTimeoutSeconds;
    }

    public Integer getOfflineTimeoutSeconds() {
        return offlineTimeoutSeconds;
    }

    public void setOfflineTimeoutSeconds(Integer offlineTimeoutSeconds) {
        this.offlineTimeoutSeconds = offlineTimeoutSeconds;
    }

    public Integer getMinimumPulses() {
        return minimumPulses;
    }

    public void setMinimumPulses(Integer minimumPulses) {
        this.minimumPulses = minimumPulses;
    }

    public Integer getSampleIntervalMs() {
        return sampleIntervalMs;
    }

    public void setSampleIntervalMs(Integer sampleIntervalMs) {
        this.sampleIntervalMs = sampleIntervalMs;
    }
}
