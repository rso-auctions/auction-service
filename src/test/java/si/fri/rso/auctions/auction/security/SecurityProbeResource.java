package si.fri.rso.auctions.auction.security;

import jakarta.annotation.security.RolesAllowed;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.jwt.JsonWebToken;

/** Endpoints that exist only in the tests, to check authentication before the real endpoints need it. */
@Path("/api/v1/test-security")
@Produces(MediaType.TEXT_PLAIN)
public class SecurityProbeResource {

  private final JsonWebToken token;

  public SecurityProbeResource(JsonWebToken token) {
    this.token = token;
  }

  @GET
  @Path("/seller")
  @RolesAllowed(Roles.SELLER)
  public String seller() {
    return token.getSubject();
  }

  @GET
  @Path("/moderator")
  @RolesAllowed(Roles.MODERATOR)
  public String moderator() {
    return token.getSubject();
  }
}
