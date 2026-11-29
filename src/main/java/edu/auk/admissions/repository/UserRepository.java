package edu.auk.admissions.repository;

import edu.auk.admissions.domain.User;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);

    /** Core Platform user id, e.g. "core-12" (FR-10). */
    Optional<User> findByPlatformUserId(String platformUserId);
}
