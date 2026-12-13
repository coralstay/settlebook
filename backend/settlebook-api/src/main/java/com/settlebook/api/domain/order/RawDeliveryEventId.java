package com.settlebook.api.domain.order;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

@Embeddable
public class RawDeliveryEventId implements Serializable {

	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "business_date", nullable = false, updatable = false)
	private LocalDate businessDate;

	protected RawDeliveryEventId() {
	}

	public RawDeliveryEventId(UUID id, LocalDate businessDate) {
		this.id = id;
		this.businessDate = businessDate;
	}

	public UUID getId() {
		return id;
	}

	public LocalDate getBusinessDate() {
		return businessDate;
	}

	@Override
	public boolean equals(Object o) {
		if (this == o) {
			return true;
		}
		if (!(o instanceof RawDeliveryEventId that)) {
			return false;
		}
		return Objects.equals(id, that.id) && Objects.equals(businessDate, that.businessDate);
	}

	@Override
	public int hashCode() {
		return Objects.hash(id, businessDate);
	}
}
