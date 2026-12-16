package si.fri.rso.auctions.auction.security;

import io.quarkus.security.UnauthorizedException;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.enterprise.context.RequestScoped;
import java.util.Optional;
import org.eclipse.microprofile.jwt.JsonWebToken;

/** The signed-in user of the current request, as the services see them: Keycloak user id and realm roles. */
@RequestScoped
public class CurrentUser {

  private final SecurityIdentity identity;

  public CurrentUser(SecurityIdentity identity) {
    this.identity = identity;
  }

  /** Keycloak user id ({@code sub} claim), or empty for an anonymous request. */
  public Optional<String> id() {
    if (identity.isAnonymous() || !(identity.getPrincipal() instanceof JsonWebToken token)) {
      return Optional.empty();
    }
    return Optional.ofNullable(token.getSubject());
  }

  /** Keycloak user id; for code that runs only behind {@code @RolesAllowed}. */
  public String requireId() {
    return id().orElseThrow(UnauthorizedException::new);
  }

  public boolean hasRole(String role) {
    return identity.hasRole(role);
  }
}
