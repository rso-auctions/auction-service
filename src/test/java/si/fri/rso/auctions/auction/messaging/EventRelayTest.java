package si.fri.rso.auctions.auction.messaging;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agroal.api.AgroalDataSource;
import io.nats.client.JetStreamManagement;
import io.nats.client.api.MessageInfo;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import si.fri.rso.auctions.auction.clients.catalog.FakeCatalog;
import si.fri.rso.auctions.auction.security.Roles;
import si.fri.rso.auctions.auction.support.AuctionSummaryRows;
import si.fri.rso.auctions.auction.support.TestTokens;
import si.fri.rso.auctions.auction.tenancy.TenantRegistry;
import si.fri.rso.auctions.auction.tenancy.TenantRequestFilter;
import si.fri.rso.auctions.contracts.catalog.v1.GetItemForAuctionResponse;
import si.fri.rso.auctions.contracts.catalog.v1.ItemForAuction;
import si.fri.rso.auctions.contracts.catalog.v1.ItemStatus;

/** The outbox relay against a real JetStream (NatsTestResource). The scheduler is off in tests: ticks by hand. */
@QuarkusTest
class EventRelayTest {

  @Inject EventRelay relay;
  @Inject NatsConnection nats;
  @Inject FakeCatalog catalog;
  @Inject AgroalDataSource dataSource;
  @Inject ObjectMapper json;

  @BeforeEach
  void reset() throws Exception {
    catalog.reset();
    catalog.alwaysAnswer(
        request ->
            io.smallrye.mutiny.Uni.createFrom()
                .item(
                    GetItemForAuctionResponse.newBuilder()
                        .setItem(
                            ItemForAuction.newBuilder()
                                .setItemId(request.getItemId())
                                .setSellerId("seller-1")
                                .setTitle("Golf")
                                .setCategoryCode("VEHICLES")
                                .setStatus(ItemStatus.ITEM_STATUS_APPROVED))
                        .build()));
    deleteAuctions();
    connected(nats);
    relay.publishPending();
    JetStreamManagement jsm = nats.get().jetStreamManagement();
    jsm.purgeStream(AuctionStream.NAME);
  }

  /** The connection opens in the background; the first test may come before it. */
  static io.nats.client.Connection connected(NatsConnection nats) throws InterruptedException {
    java.time.Instant deadline = java.time.Instant.now().plusSeconds(10);
    while (true) {
      try {
        return nats.get();
      } catch (IllegalStateException e) {
        if (java.time.Instant.now().isAfter(deadline)) {
          throw e;
        }
        Thread.sleep(50);
      }
    }
  }

  @AfterEach
  void deleteAuctions() throws SQLException {
    AuctionSummaryRows.deleteAll(dataSource, "avto", "tech");
  }

  @Test
  void publishesTheScheduledAuctionOnceWithItsTenantInTheSubject() throws Exception {
    UUID item = UUID.randomUUID();
    String auctionId = schedule("tech", item);
    assertNull(publishedAt("tech", auctionId));

    assertEquals(1, relay.publishPending());

    MessageInfo message =
        nats.get().jetStreamManagement().getLastMessage(AuctionStream.NAME, "auction.tech.AuctionScheduled");
    JsonNode event = json.readTree(message.getData());
    assertEquals(auctionId, event.path("auctionId").asText());
    assertEquals(item.toString(), event.path("itemId").asText());
    assertEquals("tech", event.path("tenantId").asText());
    assertEquals("AuctionScheduled", message.getHeaders().getFirst("Rso-Event-Type"));
    assertEquals(eventId("tech", auctionId), message.getHeaders().getFirst("Nats-Msg-Id"));
    assertNotNull(publishedAt("tech", auctionId));
    assertEquals(0, relay.publishPending());
  }

  @Test
  void keepsReservePriceAndMaximumsInsideTheService() throws Exception {
    String auctionId = schedule("avto", UUID.randomUUID());
    given()
        .header(TenantRequestFilter.TENANT_HEADER, "avto")
        .auth()
        .oauth2(TestTokens.user().subject("ana").roles(Roles.BIDDER).sign())
        .contentType(ContentType.JSON)
        .body(Map.of("maxAmount", 98765))
        .post("/api/v1/auctions/" + auctionId + "/bids")
        .then()
        .statusCode(200);

    assertEquals(2, relay.publishPending());

    JetStreamManagement jsm = nats.get().jetStreamManagement();
    JsonNode scheduled = json.readTree(jsm.getLastMessage(AuctionStream.NAME, "auction.avto.AuctionScheduled").getData());
    assertEquals(auctionId, scheduled.path("auctionId").asText());
    assertFalse(scheduled.has("reservePrice"));
    JsonNode bid = json.readTree(jsm.getLastMessage(AuctionStream.NAME, "auction.avto.BidPlaced").getData());
    assertTrue(bid.has("price"));
    assertFalse(bid.has("maxAmount"));
    assertFalse(bid.toString().contains("98765"), bid.toString());
  }

  @Test
  void publishingAgainAfterACrashStoresTheEventOnlyOnce() throws Exception {
    String auctionId = schedule("avto", UUID.randomUUID());
    relay.publishPending();
    // As if the relay had crashed after the publish and before marking the event.
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute("update " + TenantRegistry.schemaFor("avto") + ".auction_events set published_at = null");
    }

    assertEquals(1, relay.publishPending());

    assertEquals(1, nats.get().jetStreamManagement().getStreamInfo(AuctionStream.NAME).getStreamState().getMsgCount());
    assertNotNull(publishedAt("avto", auctionId));
  }

  @Test
  void publishesEveryTenantsEvents() throws Exception {
    schedule("avto", UUID.randomUUID());
    schedule("avto", UUID.randomUUID());
    schedule("tech", UUID.randomUUID());

    assertEquals(3, relay.publishPending());

    JetStreamManagement jsm = nats.get().jetStreamManagement();
    assertEquals(3, jsm.getStreamInfo(AuctionStream.NAME).getStreamState().getMsgCount());
    assertEquals(2, countSubject(jsm, "auction.avto.AuctionScheduled"));
    assertEquals(1, countSubject(jsm, "auction.tech.AuctionScheduled"));
  }

  private static long countSubject(JetStreamManagement jsm, String subject) throws Exception {
    return jsm.getStreamInfo(AuctionStream.NAME, io.nats.client.api.StreamInfoOptions.filterSubjects(subject))
        .getStreamState()
        .getSubjectMap()
        .get(subject);
  }

  private static String schedule(String tenant, UUID item) {
    return given()
        .header(TenantRequestFilter.TENANT_HEADER, tenant)
        .auth()
        .oauth2(TestTokens.user().tenant(tenant).subject("seller-1").roles(Roles.SELLER).sign())
        .contentType(ContentType.JSON)
        .body(
            Map.of(
                "itemId", item, "startingPrice", 100, "endsAt", Instant.now().plus(Duration.ofDays(2)).toString()))
        .post("/api/v1/auctions")
        .then()
        .statusCode(201)
        .extract()
        .path("id");
  }

  private String publishedAt(String tenant, String auctionId) throws SQLException {
    return column(tenant, auctionId, "published_at");
  }

  private String eventId(String tenant, String auctionId) throws SQLException {
    return column(tenant, auctionId, "event_id");
  }

  private String column(String tenant, String auctionId, String column) throws SQLException {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement();
        ResultSet rows =
            statement.executeQuery(
                "select "
                    + column
                    + " from "
                    + TenantRegistry.schemaFor(tenant)
                    + ".auction_events where stream_id = '"
                    + UUID.fromString(auctionId)
                    + "'")) {
      return rows.next() ? rows.getString(1) : null;
    }
  }
}
