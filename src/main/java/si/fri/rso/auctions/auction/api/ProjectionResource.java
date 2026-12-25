package si.fri.rso.auctions.auction.api;

import jakarta.annotation.security.RolesAllowed;
import si.fri.rso.auctions.auction.api.specs.ProjectionApiSpec;
import si.fri.rso.auctions.auction.lib.dto.ProjectionRebuild;
import si.fri.rso.auctions.auction.projections.ProjectionRebuilder;
import si.fri.rso.auctions.auction.security.Roles;

/** REST resource implementing {@link ProjectionApiSpec}, for the tenant's administrator. */
public class ProjectionResource implements ProjectionApiSpec {

  private final ProjectionRebuilder projectionRebuilder;

  public ProjectionResource(ProjectionRebuilder projectionRebuilder) {
    this.projectionRebuilder = projectionRebuilder;
  }

  @Override
  @RolesAllowed(Roles.TENANT_ADMIN)
  public ProjectionRebuild rebuild() {
    return projectionRebuilder.rebuild();
  }
}
