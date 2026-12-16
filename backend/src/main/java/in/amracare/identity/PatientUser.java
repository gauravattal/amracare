package in.amracare.identity;

/**
 * A patient signed in to the AmraCare patient app (Keycloak client amracare-patient, realm role "patient").
 * Patients belong to no hospital: the same person can visit several hospitals on AmraCare. Read from the token only.
 *
 * @param userId Keycloak subject
 * @param phone  the login mobile number, +91… (claim phone_number, normalised)
 * @param name   display name from the token, or null when the account has none yet
 */
public record PatientUser(String userId, String phone, String name) {}
