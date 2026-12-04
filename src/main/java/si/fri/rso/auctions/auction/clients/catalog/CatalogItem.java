package si.fri.rso.auctions.auction.clients.catalog;

import java.util.UUID;

/**
 * Item data from catalog-service, taken when an auction is scheduled.
 *
 * @param thumbnailUrl stable image URL, or {@code null} if the item has no image
 */
public record CatalogItem(
    UUID id, String sellerId, String title, String categoryCode, CatalogItemStatus status, String thumbnailUrl) {}
