package com.strangequark.fileservice.folder;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FolderRepository extends JpaRepository<Folder, UUID> {
    Optional<Folder> findByCollectionIdAndPath(UUID collectionId, String path);
    List<Folder> findByCollectionIdAndParentId(UUID collectionId, UUID parentId);
    List<Folder> findByCollectionId(UUID collectionId);
}
