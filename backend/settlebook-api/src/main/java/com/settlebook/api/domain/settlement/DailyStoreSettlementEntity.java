package com.settlebook.api.domain.settlement;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "daily_store_settlements")
public class DailyStoreSettlementEntity {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "store_id", nullable = false, updatable = false)
	private UUID storeId;

	@Column(name = "business_date", nullable = false, updatable = false)
	private LocalDate businessDate;

	@Column(name = "platform_code", nullable = false, length = 32, updatable = false)
	private String platformCode;

	@Column(name = "order_count", nullable = false)
	private int orderCount;

	@Column(name = "cancelled_count", nullable = false)
	private int cancelledCount;

	@Column(name = "gross_sales_krw", nullable = false)
	private long grossSalesKrw;

	@Column(name = "platform_fee_krw", nullable = false)
	private long platformFeeKrw;

	@Column(name = "royalty_fee_krw", nullable = false)
	private long royaltyFeeKrw;

	@Column(name = "delivery_fee_krw", nullable = false)
	private long deliveryFeeKrw;

	@Column(name = "coupon_hq_krw", nullable = false)
	private long couponHqKrw;

	@Column(name = "coupon_store_krw", nullable = false)
	private long couponStoreKrw;

	@Column(name = "vat_amount_krw", nullable = false)
	private long vatAmountKrw;

	@Column(name = "net_settlement_krw", nullable = false)
	private long netSettlementKrw;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected DailyStoreSettlementEntity() {
	}

	public UUID getId() {
		return id;
	}
}
