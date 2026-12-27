package in.amracare.api;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.*;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * The staff API description (DEV-013), served at /v3/api-docs/staff outside production and committed as
 * api/openapi.json, from which the web app's TypeScript client is generated; and the patient API (DEV-015),
 * /v3/api-docs/patient → api/openapi-patient.json → the mobile app's client. Webhooks, /internal and /api/ops are
 * not part of it (they are not called by the apps). Fixed server "/" and sorted keys keep the file stable.
 */
@Configuration
class OpenApiConfig {
    @Bean
    OpenAPI amracareOpenApi() {
        return new OpenAPI()
            .info(new Info().title("AmraCare staff API").version("v1")
                .description("Errors are RFC 9457 problem JSON with fields code and requestId (docs/DEVELOPMENT.md 5.7). "
                    + "Saving requests take an Idempotency-Key header (9b)."))
            .servers(List.of(new Server().url("/")))
            .components(new Components().addSecuritySchemes("keycloak",
                new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
            .addSecurityItem(new SecurityRequirement().addList("keycloak"));
    }

    @Bean
    GroupedOpenApi staffApi() {
        return GroupedOpenApi.builder().group("staff")
            .pathsToMatch("/api/**")
            .pathsToExclude("/api/webhooks/**", "/api/ops/**", "/api/test/**", "/api/patient/**", "/api/lab-bridge/**")
            .addOpenApiCustomizer(api -> { if (api.getComponents() != null) api.getComponents().addSchemas("ProblemDetail", problemSchema()); })
            .build();
    }

    /** The patient app's API (DEV-015): /api/patient/** only, committed as api/openapi-patient.json. */
    @Bean
    GroupedOpenApi patientApi() {
        return GroupedOpenApi.builder().group("patient")
            .pathsToMatch("/api/patient/**")
            .addOpenApiCustomizer(api -> {
                api.setInfo(new Info().title("AmraCare patient API").version("v1")
                    .description("For the patient mobile app. Tokens from Keycloak client amracare-patient only. "
                        + "Errors are RFC 9457 problem JSON with fields code and requestId (docs/DEVELOPMENT.md 5.7)."));
                if (api.getComponents() != null) api.getComponents().addSchemas("ProblemDetail", problemSchema());
            })
            .build();
    }

    /**
     * The error body as it really leaves ProblemHandler: Spring's ProblemDetail puts its extra properties at the top
     * level, which springdoc cannot see, so the schema is written out here.
     */
    static Schema<?> problemSchema() {
        return new ObjectSchema()
            .description("RFC 9457 problem. 'code' is stable and machine-readable; 'detail' is plain words for staff.")
            .addProperty("type", new StringSchema().format("uri"))
            .addProperty("title", new StringSchema())
            .addProperty("status", new IntegerSchema())
            .addProperty("detail", new StringSchema())
            .addProperty("instance", new StringSchema().format("uri"))
            .addProperty("code", new StringSchema().description("e.g. forbidden, sign-in-again, invalid-input, series-not-set-up"))
            .addProperty("requestId", new StringSchema().description("Matches the server log line and audit rows"))
            .addProperty("permission", new StringSchema().description("Only for code=forbidden: the missing permission"))
            .addProperty("fields", new MapSchema().additionalProperties(new StringSchema()).description("Only for code=invalid-input: field → message"))
            .required(java.util.List.of("type", "title", "status", "code"))
            .additionalProperties(true);
    }
}
