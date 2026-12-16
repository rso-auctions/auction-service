package si.fri.rso.auctions.auction.security;

/** Realm roles of Keycloak (realm rso-auctions), as they appear in {@code realm_access.roles} of the token. */
public final class Roles {

  public static final String BIDDER = "bidder";
  public static final String SELLER = "seller";
  public static final String MODERATOR = "moderator";
  public static final String TENANT_ADMIN = "tenant-admin";

  private Roles() {}
}
