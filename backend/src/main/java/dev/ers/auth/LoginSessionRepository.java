package dev.ers.auth;

import java.time.Instant;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface LoginSessionRepository extends JpaRepository<LoginSession, String> {

	@Modifying
	@Query("delete from LoginSession s where s.lastSeen < :idle or s.createdAt < :started")
	int deleteExpired(@Param("idle") Instant idleBefore, @Param("started") Instant startedBefore);

	@Modifying
	@Query("delete from LoginSession s where s.username = :username")
	int deleteByUsername(@Param("username") String username);
}
