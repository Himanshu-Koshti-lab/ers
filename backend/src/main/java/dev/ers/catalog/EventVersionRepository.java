package dev.ers.catalog;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

interface EventVersionRepository extends JpaRepository<EventVersion, Long> {

	List<EventVersion> findByEventIdOrderByVersionDesc(Long eventId);

	Optional<EventVersion> findByEventIdAndVersion(Long eventId, int version);
}
