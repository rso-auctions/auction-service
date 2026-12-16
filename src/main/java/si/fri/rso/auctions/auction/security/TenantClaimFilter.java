package si.fri.rso.auctions.auction.security;

import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.Priority;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;
import org.eclipse.microprofile.jwt.JsonWebToken;
import si.fri.rso.auctions.auction.lib.dto.ErrorResponse;
import si.fri.rso.auctions.auction.tenancy.TenantContext;
import si.fri.rso.auctions.auction.tenancy.TenantRequestFilter;

/**
 * A signed-in user acts only in their own tenant: the {@code tenant} claim of the access token (a Keycloak user
 * attribute that only administrators set) must equal the request's tenant, which the gateway sets from the host.
 * Without this check a user of one auction house could call another one's host with their token. Anonymous requests
 * pass; endpoints that need a user say so with {@code @RolesAllowed}.
 *
 * <p>Runs after {@link TenantRequestFilter}, so the request's tenant is known and valid here.
 */
@Provider
@Priority(Priorities.AUTHORIZATION)
public class TenantClaimFilter implements ContainerRequestFilter {

  public static final String TENANT_CLAIM = "tenant";

  private final SecurityIdentity identity;
  private final TenantContext tenantContext;

  public TenantClaimFilter(SecurityIdentity identity, TenantContext tenantContext) {
    this.identity = identity;
    this.tenantContext = tenantContext;
  }

  /**
   * Whether the user may act in the tenant: anonymous users may (they only read public data), signed-in users only in
   * the tenant of their token. Also used by the GraphQL API, which JAX-RS filters do not cover.
   */
  public static boolean mayActIn(SecurityIdentity identity, String tenantId) {
    if (identity.isAnonymous()) {
      return true;
    }
    // Only a single string counts: a tenant attribute with several values (a JSON array) is no tenant, not a 500.
    Object claimed =
        identity.getPrincipal() instanceof JsonWebToken token ? token.getClaim(TENANT_CLAIM) : null;
    return claimed instanceof String tenant && tenant.equals(tenantId);
  }

  @Override
  public void filter(ContainerRequestContext request) {
    if (!mayActIn(identity, tenantContext.getTenantId().orElse(null))) {
      request.abortWith(
          Response.status(Response.Status.FORBIDDEN)
              .type(MediaType.APPLICATION_JSON)
              .entity(new ErrorResponse("TENANT_MISMATCH", "The user does not belong to this tenant."))
              .build());
    }
  }
}
