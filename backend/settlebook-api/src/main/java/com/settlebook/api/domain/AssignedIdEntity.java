// ---
// title: settlebook-api/domain/AssignedIdEntity
// description: '사전 할당 식별자(UUID·복합 키) JPA 엔티티의 SELECT 없는 직접 INSERT(Persistable)와 Hibernate 프록시 안전 equals/hashCode 공통 기반 클래스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] UUID·복합 키를 애플리케이션에서 사전 생성하는 모든 JPA 엔티티가 Persistable<ID>를 구현하지 않으면
//   Spring Data save()가 매 삽입마다 em.merge()를 호출해 불필요한 선행 SELECT를 유발하며, 기본 Object.equals()는
//   Hibernate 프록시·준영속 경계에서 식별자 동등성을 깨뜨린다.
// [동작] @Transient isNew 플래그와 @PostLoad/@PostPersist 콜백으로 신규 삽입 시 em.persist()를 강제하고,
//   Hibernate.getClass() 기반 프록시 언래핑 equals() 및 클래스 기반 불변 hashCode()를 모든 하위 엔티티에 통일 제공한다.
// [확인] ArchitectureBoundaryTest(AssignedId Persistable 및 equals/hashCode 규칙) 및 전체 PostgreSQL 18 통합 테스트로 검증한다.
// [한계] 식별자가 null인 미초기화 엔티티 간 동등성 비교는 동일 인스턴스 참조일 때만 참을 반환한다.

package com.settlebook.api.domain;

import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Transient;
import java.util.Objects;
import org.hibernate.Hibernate;
import org.springframework.data.domain.Persistable;

/**
 * Shared JPA base class for pre-assigned identifier entities enforcing Persistable.isNew()
 * (eliminating merge-triggered SELECT-before-INSERT) and Hibernate-proxy-safe equals/hashCode.
 */
@MappedSuperclass
public abstract class AssignedIdEntity<ID> implements Persistable<ID> {

	@Transient
	private boolean isNew = true;

	protected AssignedIdEntity() {
	}

	@Override
	public boolean isNew() {
		return isNew;
	}

	@PostLoad
	@PostPersist
	protected void markNotNew() {
		this.isNew = false;
	}

	@Override
	public boolean equals(Object other) {
		if (this == other) {
			return true;
		}
		if (other == null) {
			return false;
		}
		Class<?> thisClass = Hibernate.getClass(this);
		Class<?> otherClass = Hibernate.getClass(other);
		if (!thisClass.equals(otherClass)) {
			return false;
		}
		AssignedIdEntity<?> that = (AssignedIdEntity<?>) other;
		ID thisId = getId();
		return thisId != null && Objects.equals(thisId, that.getId());
	}

	@Override
	public int hashCode() {
		return Hibernate.getClass(this).hashCode();
	}
}
