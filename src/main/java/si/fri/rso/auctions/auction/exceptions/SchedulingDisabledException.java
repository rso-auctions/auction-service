package si.fri.rso.auctions.auction.exceptions;

/** Scheduling auctions is turned off for the tenant for now (feature flag in the rules file). */
public class SchedulingDisabledException extends RuntimeException {

  public SchedulingDisabledException() {
    super("New auctions cannot be scheduled right now. Try again later.");
  }
}
