package dev.ers.catalog;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

interface EventTypeRepository extends JpaRepository<EventType, Long> {

	Optional<EventType> findByName(String name);

	List<EventType> findAllByOrderByName();
}
