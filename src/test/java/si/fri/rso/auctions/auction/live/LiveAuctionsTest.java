package si.fri.rso.auctions.auction.live;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agroal.api.AgroalDataSource;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import si.fri.rso.auctions.auction.clients.catalog.FakeCatalog;
import si.fri.rso.auctions.auction.messaging.EventRelay;
import si.fri.rso.auctions.auction.security.Roles;
import si.fri.rso.auctions.auction.support.AuctionSummaryRows;
import si.fri.rso.auctions.auction.support.TestTokens;
import si.fri.rso.auctions.auction.tenancy.TenantRequestFilter;

/** Real Server-Sent Events over HTTP; events go through a real NATS. The scheduler is off: ticks by hand. */
@QuarkusTest
class LiveAuctionsTest {

  @TestHTTPResource("/api/v1/live/auctions/")
  URI live;

  @Inject LiveAuctions liveAuctions;
  @Inject EventRelay relay;
  @Inject FakeCatalog catalog;
  @Inject AgroalDataSource dataSource;
  @Inject ObjectMapper json;

  @BeforeEach
  @AfterEach
  void reset() throws SQLException {
    catalog.reset();
    AuctionSummaryRows.deleteAll(dataSource, "avto", "tech");
  }

  /** An open stream; its events arrive in the queue. */
  private final class Stream implements AutoCloseable {
    private final BlockingQueue<String> events = new LinkedBlockingQueue<>();
    private final InputStream body;

    Stream(String auctionId) throws IOException, InterruptedException {
      HttpResponse<InputStream> response =
          HttpClient.newHttpClient()
              .send(
                  HttpRequest.newBuilder(live.resolve(auctionId))
                      .header(TenantRequestFilter.TENANT_HEADER, "avto")
                      .build(),
                  HttpResponse.BodyHandlers.ofInputStream());
      assertEquals(200, response.statusCode());
      assertTrue(response.headers().firstValue("Content-Type").orElseThrow().startsWith("text/event-stream"));
      body = response.body();
      Thread.ofVirtual()
          .start(
              () -> {
                try (BufferedReader lines =
                    new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                  for (String line; (line = lines.readLine()) != null; ) {
                    if (line.startsWith("data:")) {
                      events.add(line.substring("data:".length()));
                    }
                  }
                } catch (IOException e) {
                  // closed by the test
                }
              });
    }

    JsonNode next() throws Exception {
      String data = events.poll(5, TimeUnit.SECONDS);
      assertTrue(data != null, "no event within 5 s");
      return json.readTree(data);
    }

    void assertQuiet() throws InterruptedException {
      assertNull(events.poll(500, TimeUnit.MILLISECONDS));
    }

    @Override
    public void close() throws IOException {
      body.close();
    }
  }

  private static RequestSpecification as(String user, String role) {
    return given()
        .header(TenantRequestFilter.TENANT_HEADER, "avto")
        .auth()
        .oauth2(TestTokens.user().subject(user).roles(role).sign())
        .contentType(ContentType.JSON);
  }

  private static String schedule() {
    return as("seller-1", Roles.SELLER)
        .body(
            Map.of(
                "itemId", UUID.randomUUID(),
                "startingPrice", 100,
                "endsAt", Instant.now().plus(Duration.ofDays(3)).toString()))
        .post("/api/v1/auctions")
        .then()
        .statusCode(201)
        .extract()
        .path("id");
  }

  private static void bid(String auctionId, String bidder, int max) {
    as(bidder, Roles.BIDDER).body(Map.of("maxAmount", max)).post("/api/v1/auctions/" + auctionId + "/bids").then()
        .statusCode(200);
  }

  /** Publishes what waits, so nothing but the test's own bids goes through NATS afterwards; NATS may still connect. */
  private void natsReady() throws InterruptedException {
    Instant deadline = Instant.now().plusSeconds(10);
    while (relay.publishPending() == 0 && Instant.now().isBefore(deadline)) {
      Thread.sleep(50);
    }
    liveAuctions.subscribe();
  }

  @Test
  void showsTheAuctionAtOnceAndEveryVisibleBid() throws Exception {
    String id = schedule();
    natsReady();
    try (Stream stream = new Stream(id)) {
      JsonNode now = stream.next();
      assertEquals(100, now.get("currentPrice").asInt());
      assertEquals(id, now.get("id").asText());

      bid(id, "ana", 500);
      relay.publishPending();
      assertEquals(1, stream.next().get("bidCount").asInt());

      bid(id, "ana", 900); // only the bidder may know about this one
      relay.publishPending();
      stream.assertQuiet();

      bid(id, "bor", 600);
      relay.publishPending();
      JsonNode last = stream.next();
      assertEquals(605, last.get("currentPrice").asInt());
      assertTrue(last.findValue("leaderId") == null && last.findValue("maxAmount") == null);
    }
  }

  @Test
  void aMissedEventIsMadeUpForByTheNextRefresh() throws Exception {
    String id = schedule();
    try (Stream stream = new Stream(id)) {
      stream.next();
      bid(id, "ana", 500); // never published
      stream.assertQuiet();

      liveAuctions.refreshAll();

      assertEquals(1, stream.next().get("bidCount").asInt());
      liveAuctions.refreshAll();
      stream.assertQuiet();
    }
  }

  @Test
  void aClosedStreamIsForgotten() throws Exception {
    String id = schedule();
    int before = liveAuctions.watcherCount();
    try (Stream stream = new Stream(id)) {
      stream.next();
      assertEquals(before + 1, liveAuctions.watcherCount());
    }
    Instant deadline = Instant.now().plusSeconds(10);
    while (liveAuctions.watcherCount() > before && Instant.now().isBefore(deadline)) {
      Thread.sleep(50);
    }
    assertEquals(before, liveAuctions.watcherCount());
  }

  @Test
  void anUnknownAuctionIsNotFound() {
    given().header(TenantRequestFilter.TENANT_HEADER, "avto").get("/api/v1/live/auctions/" + UUID.randomUUID())
        .then().statusCode(404).body("code", is("AUCTION_NOT_FOUND"));
    String id = schedule();
    given().header(TenantRequestFilter.TENANT_HEADER, "tech").get("/api/v1/live/auctions/" + id)
        .then().statusCode(404);
  }
}
