package com.cba.sdae.filter;

import com.cba.sdae.service.LoginAttemptService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Component
public class BruteForceProtectionFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(BruteForceProtectionFilter.class);

    private final LoginAttemptService loginAttemptService;

    public BruteForceProtectionFilter(LoginAttemptService loginAttemptService) {
        this.loginAttemptService = loginAttemptService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain)
            throws ServletException, IOException {

        String requestURI = request.getRequestURI();

        // Aplica proteção contra força bruta em requisições de formulário POST /login
        // (A API REST /api/auth/login gerencia o bloqueio diretamente no AuthRestController com parsing JSON)
        if ("POST".equalsIgnoreCase(request.getMethod()) && requestURI.equals("/login")) {
            String clientIP = getClientIP(request);
            String loginIdentifier = getLoginIdentifier(request);

            // Bloqueia com base na combinação de IP e identificador de login
            String blockKey = clientIP + ":" + loginIdentifier;

            if (loginAttemptService.isBlocked(blockKey)) {
                log.warn("Tentativa de login bloqueada para IP: {}, Identificador: {}", clientIP, loginIdentifier);
                response.sendRedirect("/login?bloqueado=true");
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    private String getClientIP(HttpServletRequest request) {
        return request.getRemoteAddr();
    }

    private String getLoginIdentifier(HttpServletRequest request) {
        // For form login, get from parameters
        String username = request.getParameter("email");
        if (username != null && !username.isBlank()) {
            return username.trim().toLowerCase();
        }

        // For REST API login, handled in AuthRestController
        return "unknown";
    }
}