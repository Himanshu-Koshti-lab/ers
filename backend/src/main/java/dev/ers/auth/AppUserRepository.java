package dev.ers.auth;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

interface AppUserRepository extends JpaRepository<AppUser, String> {

	long countByRole(Role role);

	List<AppUser> findAllByOrderByUsername();
}
