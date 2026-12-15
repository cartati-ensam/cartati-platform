package com.bankati.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Point d'entrée unique de CardFlow : toutes les requêtes des clients passent ici
 * et sont routées vers le bon service.
 *
 * L'identité est vérifiée ici : voir JwtAuthenticationFilter (JWT obligatoire, X-User-Id réécrit).
 */
@SpringBootApplication
public class GatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }
}
