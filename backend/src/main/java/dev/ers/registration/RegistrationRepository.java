package dev.ers.registration;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

interface RegistrationRepository extends JpaRepository<Registration, Long> {

	List<Registration> findAllByOrderByIdDesc();

	List<Registration> findByRequestedByOrderByIdDesc(String requestedBy);

	Optional<Registration> findByKeyHash(String keyHash);

	boolean existsByAppAndEventIdAndVersionAndDirectionAndStatusIn(String app, Long eventId, int version,
			Direction direction, Collection<Status> statuses);

	long countByStatus(Status status);

	List<Registration> findByStatusAndDirection(Status status, Direction direction);
}
