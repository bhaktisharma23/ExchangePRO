package com.exchangepro.matching;

import java.util.UUID;

/** Cancel a resting order. {@code ownerId} must match the order's owner (checked inside the engine too). */
public record CancelRequest(UUID orderId, UUID ownerId, String symbol) {}
