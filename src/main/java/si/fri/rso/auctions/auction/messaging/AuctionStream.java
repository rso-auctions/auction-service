package si.fri.rso.auctions.auction.messaging;

import io.nats.client.JetStreamApiException;
import io.nats.client.JetStreamManagement;
import io.nats.client.api.DiscardPolicy;
import io.nats.client.api.RetentionPolicy;
import io.nats.client.api.StorageType;
import io.nats.client.api.StreamConfiguration;
import java.io.IOException;
import java.time.Duration;

/**
 * The stream AUCTIONS, owned by auction-service: it is created and updated by the code that writes it. Bounded, as
 * the platform requires of every stream (at most 1 GiB, old messages dropped first): the event log in the database
 * stays the source of truth, the stream only has to cover the time a consumer may be down.
 */
final class AuctionStream {

  static final String NAME = "AUCTIONS";
  /** JetStream's error code for a stream that does not exist. */
  private static final int STREAM_NOT_FOUND = 10059;

  static final StreamConfiguration CONFIGURATION =
      StreamConfiguration.builder()
          .name(NAME)
          .description("Auction events of auction-service, subjects auction.<tenant>.<type>")
          .subjects("auction.>")
          .storageType(StorageType.File)
          .retentionPolicy(RetentionPolicy.Limits)
          .maxAge(Duration.ofDays(7))
          .maxBytes(512L * 1024 * 1024)
          .discardPolicy(DiscardPolicy.Old)
          .replicas(1)
          // Publishes carry the event id as Nats-Msg-Id: a retry within this window is stored only once.
          .duplicateWindow(Duration.ofMinutes(2))
          .build();

  private AuctionStream() {}

  /** Subject of one event: the tenant lets each consumer take only its own tenants' events. */
  static String subject(String tenantId, String type) {
    return "auction." + tenantId + "." + type;
  }

  /** Creates the stream, or brings its configuration up to date. */
  static void ensure(JetStreamManagement jsm) throws IOException, JetStreamApiException {
    try {
      jsm.getStreamInfo(NAME);
      jsm.updateStream(CONFIGURATION);
    } catch (JetStreamApiException e) {
      if (e.getApiErrorCode() != STREAM_NOT_FOUND) {
        throw e;
      }
      jsm.addStream(CONFIGURATION);
    }
  }
}
