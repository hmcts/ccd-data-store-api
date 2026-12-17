# CSRF migration guide (CME-981)

## Current authentication

CCD Data Store disables CSRF protection because protected API requests use stateless bearer JWT authentication.
Clients explicitly supply the JWT in the `Authorization` header on each request. Browsers can automatically send
authentication cookies, so introducing cookie-based authentication changes the CSRF risk. [API security](api/security.md#user-authentication) · [Spring Security CSRF guidance](https://docs.spring.io/spring-security/reference/6.5/features/exploits/csrf.html)

## Before introducing cookie-based authentication

1. Enable CSRF protection in the Spring Security filter chain that accepts the authentication cookie. Require CSRF
   validation for state-changing requests.
2. Update browser clients to obtain a CSRF token and send it in the configured request header on state-changing
   requests. Document how clients obtain the token and which header they must use in the API security docs.
3. Add integration tests using an authenticated session. Verify that missing and invalid tokens return `403` without
   applying the change, and that a valid token allows an otherwise authorized request.
