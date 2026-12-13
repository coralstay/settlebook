package com.settlebook.api.ingestion;

import tools.jackson.databind.JsonNode;

public interface DeliveryPlatformNormalizer {

	String platformCode();

	NormalizedDeliveryCommand normalize(JsonNode payload);
}
