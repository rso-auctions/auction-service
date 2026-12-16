package si.fri.rso.auctions.auction.security;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.specification.RequestSpecification;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import si.fri.rso.auctions.auction.support.TestTokens;
import si.fri.rso.auctions.auction.tenancy.TenantRequestFilter;

@QuarkusTest
class SecurityTest {

  private static final String SELLER_ENDPOINT = "/api/v1/test-security/seller";

  private static RequestSpecification inTenant(String tenant) {
    return given().header(TenantRequestFilter.TENANT_HEADER, tenant);
  }

  private static RequestSpecification inAvtoWith(TestTokens token) {
    return inTenant("avto").auth().oauth2(token.sign());
  }

  @Test
  void acceptsValidTokenWithRoleAndMatchingTenant() {
    inAvtoWith(TestTokens.user().subject("seller-7").roles(Roles.SELLER))
        .get(SELLER_ENDPOINT)
        .then()
        .statusCode(200)
        .body(is("seller-7"));
  }

  @Test
  void requiresTokenForProtectedEndpoint() {
    inTenant("avto").get(SELLER_ENDPOINT).then().statusCode(401);
  }

  @Test
  void rejectsMissingRole() {
    inAvtoWith(TestTokens.user().roles(Roles.SELLER))
        .get("/api/v1/test-security/moderator")
        .then()
        .statusCode(403);
  }

  @Test
  void rejectsTokenOfAnotherTenant() {
    inTenant("tech")
        .auth()
        .oauth2(TestTokens.user().tenant("avto").roles(Roles.SELLER).sign())
        .get(SELLER_ENDPOINT)
        .then()
        .statusCode(403)
        .body("code", is("TENANT_MISMATCH"));
  }

  @Test
  void rejectsTenantClaimWithSeveralValues() {
    inAvtoWith(TestTokens.user().tenantClaim(java.util.List.of("avto", "tech")).roles(Roles.SELLER))
        .get(SELLER_ENDPOINT)
        .then()
        .statusCode(403)
        .body("code", is("TENANT_MISMATCH"));
  }

  @Test
  void rejectsTokenWithoutTenantClaim() {
    inAvtoWith(TestTokens.user().tenant(null).roles(Roles.SELLER))
        .get(SELLER_ENDPOINT)
        .then()
        .statusCode(403)
        .body("code", is("TENANT_MISMATCH"));
  }

  @Test
  void checksTenantOnPublicEndpointsToo() {
    inTenant("tech")
        .auth()
        .oauth2(TestTokens.user().tenant("avto").sign())
        .get("/api/v1/auctions")
        .then()
        .statusCode(403)
        .body("code", is("TENANT_MISMATCH"));
  }

  @Test
  void rejectsInvalidTokenOnPublicEndpoint() {
    inAvtoWith(TestTokens.user().expiresAt(Instant.now().minusSeconds(600)))
        .get("/api/v1/auctions")
        .then()
        .statusCode(401);
  }

  @Test
  void rejectsBearerValueThatIsNoJwt() {
    inTenant("avto").auth().oauth2("not-a-jwt").get(SELLER_ENDPOINT).then().statusCode(401);
  }

  @Test
  void keepsPublicEndpointsOpenWithoutToken() {
    inTenant("avto").get("/api/v1/auctions").then().statusCode(200);
  }

  @Test
  void rejectsWrongAudience() {
    inAvtoWith(TestTokens.user().audience("account").roles(Roles.SELLER))
        .get(SELLER_ENDPOINT)
        .then()
        .statusCode(401);
  }

  @Test
  void rejectsWrongIssuer() {
    inAvtoWith(
            TestTokens.user()
                .issuer("https://evil.test/auth/realms/rso-auctions")
                .roles(Roles.SELLER))
        .get(SELLER_ENDPOINT)
        .then()
        .statusCode(401);
  }

  @Test
  void rejectsExpiredToken() {
    inAvtoWith(TestTokens.user().expiresAt(Instant.now().minusSeconds(600)).roles(Roles.SELLER))
        .get(SELLER_ENDPOINT)
        .then()
        .statusCode(401);
  }

  @Test
  void rejectsTokenWithBrokenSignature() {
    String token = TestTokens.user().roles(Roles.SELLER).sign();
    String tampered = token.substring(0, token.length() - 4) + "AAAA";
    inTenant("avto").auth().oauth2(tampered).get(SELLER_ENDPOINT).then().statusCode(401);
  }

  @Test
  void rejectsMissingTenantWithValidToken() {
    given()
        .auth()
        .oauth2(TestTokens.user().roles(Roles.SELLER).sign())
        .get(SELLER_ENDPOINT)
        .then()
        .statusCode(400)
        .body("code", is("TENANT_MISSING"));
  }
}
