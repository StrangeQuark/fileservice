package com.strangequark.fileservice.folder;

import com.strangequark.fileservice.collection.Collection;
import com.strangequark.fileservice.utility.StringEncryptDecryptConverter;
import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "folders", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"collection_id", "folder_path"})
}, indexes = {
        @Index(name = "folders_collection_parent_idx", columnList = "collection_id,parent_id")
})
public class Folder {
    @Id
    @GeneratedValue
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "collection_id", nullable = false)
    private Collection collection;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_id")
    private Folder parent;
    @Column(name = "folder_path", nullable = false, length = 2048)
    @Convert(converter = StringEncryptDecryptConverter.class)
    private String path;

    public Folder() {

    }

    public Folder(Collection collection, Folder parent, String path) {
        this.collection = collection;
        this.parent = parent;
        this.path = path;
    }

    public UUID getId() {
        return id;
    }

    public Collection getCollection() {
        return collection;
    }

    public Folder getParent() {
        return parent;
    }

    public String getPath() {
        return path;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public void setCollection(Collection collection) {
        this.collection = collection;
    }

    public void setParent(Folder parent) {
        this.parent = parent;
    }

    public void setPath(String path) {
        this.path = path;
    }
}
