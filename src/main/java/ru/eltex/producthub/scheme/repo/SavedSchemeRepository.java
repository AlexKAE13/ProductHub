package ru.eltex.producthub.scheme.repo;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import ru.eltex.producthub.scheme.domain.SavedScheme;

public interface SavedSchemeRepository extends JpaRepository<SavedScheme, Long> {

    <T> List<T> findByOwnerIdAndDeletedFalseOrderByUpdatedAtDescIdDesc(Long ownerId, Class<T> projection);

    Optional<SavedScheme> findByIdAndOwnerIdAndDeletedFalse(Long id, Long ownerId);

    Optional<SavedScheme> findByOwnerIdAndCreationKey(Long ownerId, String creationKey);
}
