package com.cba.sdae.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * DTO de entrada para criação e atualização de sensores via API REST,
 * impedindo mass assignment em apiKey, status interno, contadores e soft-delete.
 */
public class SensorRequestDTO {

    @NotBlank(message = "Modelo do sensor é obrigatório")
    @Size(min = 2, max = 50, message = "Modelo deve ter entre 2 e 50 caracteres")
    private String modelo;

    @Size(max = 255, message = "Descrição deve ter no máximo 255 caracteres")
    private String descricao;

    @Size(max = 50, message = "Tipo deve ter no máximo 50 caracteres")
    private String tipo;

    @DecimalMin(value = "0.0", message = "Leitura deve ser maior ou igual a 0")
    @DecimalMax(value = "100.0", message = "Leitura deve ser menor ou igual a 100")
    private Double leituraAtual;

    private Long esteiraId;

    public String getModelo() {
        return modelo;
    }

    public void setModelo(String modelo) {
        this.modelo = modelo;
    }

    public String getDescricao() {
        return descricao;
    }

    public void setDescricao(String descricao) {
        this.descricao = descricao;
    }

    public String getTipo() {
        return tipo;
    }

    public void setTipo(String tipo) {
        this.tipo = tipo;
    }

    public Double getLeituraAtual() {
        return leituraAtual;
    }

    public void setLeituraAtual(Double leituraAtual) {
        this.leituraAtual = leituraAtual;
    }

    public Long getEsteiraId() {
        return esteiraId;
    }

    public void setEsteiraId(Long esteiraId) {
        this.esteiraId = esteiraId;
    }
}
