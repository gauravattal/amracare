/**
 * Synthetic data for local development and the CI test environment (DEV-017): a demo hospital with branches,
 * thousands of made-up patients, and staff and patient logins in Keycloak. No real person's data, ever.
 * Off unless amracare.seed.enabled=true (profiles local and ci); refuses to run unless WhatsApp and SMS are fake.
 * See docs/DEVELOPMENT.md section 12.5.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Synthetic data (local and CI only)")
package in.amracare.devdata;
