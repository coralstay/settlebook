package com.settlebook.api.domain.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "normalized_orders")
public class NormalizedOrderEntity {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "store_id", nullable = false, updatable = false)
	private UUID storeId;

	@Column(name = "raw_event_id", nullable = false, updatable = false)
	private UUID rawEventId;

	@Column(name = "business_date", nullable = false, updatable = false)
	private LocalDate businessDate;

	@Column(name = "platform_code", nullable = false, length = 32, updatable = false)
	private String platformCode;

	@Column(name = "external_order_id", nullable = false, length = 128, updatable = false)
	private String externalOrderId;

	@Column(name = "order_status", nullable = false, length = 32)
	private String orderStatus;

	@Column(name = "ordered_at", nullable = false, updatable = false)
	private Instant orderedAt;

	@Column(name = "gross_amount_krw", nullable = false)
	private long grossAmountKrw;

	@Column(name = "delivery_fee_krw", nullable = false)
	private long deliveryFeeKrw;

	@Column(name = "platform_coupon_krw", nullable = false)
	private long platformCouponKrw;

	@Column(name = "hq_coupon_krw", nullable = false)
	private long hqCouponKrw;

	@Column(name = "store_coupon_krw", nullable = false)
	private long storeCouponKrw;

	@Column(name = "vat_exempt_krw", nullable = false)
	private long vatExemptKrw;

	@Column(name = "net_payment_krw", nullable = false)
	private long netPaymentKrw;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected NormalizedOrderEntity() {
	}

	public NormalizedOrderEntity(
		UUID id,
		UUID tenantId,
		UUID storeId,
		UUID rawEventId,
		LocalDate businessDate,
		String platformCode,
		String externalOrderId,
		String orderStatus,
		Instant orderedAt,
		long grossAmountKrw,
		long deliveryFeeKrw,
		long platformCouponKrw,
		long hqCouponKrw,
		long storeCouponKrw,
		long vatExemptKrw,
		long netPaymentKrw,
		Instant createdAt,
		Instant updatedAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.storeId = storeId;
		this.rawEventId = rawEventId;
		this.businessDate = businessDate;
		this.platformCode = platformCode;
		this.externalOrderId = externalOrderId;
		this.orderStatus = orderStatus;
		this.orderedAt = orderedAt;
		this.grossAmountKrw = grossAmountKrw;
		this.deliveryFeeKrw = deliveryFeeKrw;
		this.platformCouponKrw = platformCouponKrw;
		this.hqCouponKrw = hqCouponKrw;
		this.storeCouponKrw = storeCouponKrw;
		this.vatExemptKrw = vatExemptKrw;
		this.netPaymentKrw = netPaymentKrw;
		this.createdAt = createdAt;
		this.updatedAt = updatedAt;
	}

	public UUID getId() {
		return id;
	}

	public UUID getTenantId() {
		return tenantId;
	}

	public LocalDate getBusinessDate() {
		return businessDate;
	}

	public long getNetPaymentKrw() {
		return netPaymentKrw;
	}
}
