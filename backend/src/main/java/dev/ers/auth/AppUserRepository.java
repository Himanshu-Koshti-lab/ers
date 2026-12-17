package dev.ers.auth;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

interface AppUserRepository extends JpaRepository<AppUser, String> {

	long countByRole(Role role);

	List<AppUser> findAllByOrderByUsername();

	Optional<AppUser> findByHeimdallSub(String heimdallSub);
}
