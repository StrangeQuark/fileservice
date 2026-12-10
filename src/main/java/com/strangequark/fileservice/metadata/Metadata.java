package com.strangequark.fileservice.metadata;

import com.fasterxml.jackson.annotation.JsonBackReference;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.strangequark.fileservice.folder.Folder;
import com.strangequark.fileservice.collection.Collection;
import com.strangequark.fileservice.utility.LocalDateTimeEncryptDecryptConverter;
import com.strangequark.fileservice.utility.LongEncryptDecryptConverter;
import com.strangequark.fileservice.utility.StringEncryptDecryptConverter;
import jakarta.persistence.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "metadata", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"collection_id", "file_name"})
}, indexes = {
        @Index(name = "metadata_collection_folder_idx", columnList = "collection_id,folder_id")
})
public class Metadata {

    public Metadata() {

    }

    public Metadata(Collection collection, String fileName, String fileUUID, String fileType, Long fileSize, String iv, String encryptionVersion) {
        this.collection = collection;
        this.fileName = fileName;
        this.fileUUID = fileUUID;
        this.fileType = fileType;
        this.fileSize = fileSize;
        this.iv = iv;
        this.encryptionVersion = encryptionVersion;
    }

    @Id
    @GeneratedValue
    private UUID id;

    @ManyToOne
    @JoinColumn(name = "collection_id", nullable = false)
    @JsonBackReference
    private Collection collection;

    @Column(name = "file_name", nullable = false, length = 2048)
    @Convert(converter = StringEncryptDecryptConverter.class)
    private String fileName;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "folder_id")
    @JsonIgnore
    private Folder folder;

    public Folder getFolder() {
        return folder;
    }

    public void setFolder(Folder folder) {
        this.folder = folder;
    }

    @Convert(converter = StringEncryptDecryptConverter.class)
    @Column(nullable = false, length = 2048)
    private String fileUUID;

    @Convert(converter = StringEncryptDecryptConverter.class)
    @Column(nullable = false, columnDefinition = "TEXT")
    private String fileType;

    @Convert(converter = LongEncryptDecryptConverter.class)
    @Column(nullable = false)
    private Long fileSize;

    @Convert(converter = StringEncryptDecryptConverter.class)
    @Column(nullable = false)
    private String iv;

    @Column(name = "encryption_version")
    private String encryptionVersion;

    @Column(name = "created_at", nullable = false, updatable = false)
    @Convert(converter = LocalDateTimeEncryptDecryptConverter.class)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    @Convert(converter = LocalDateTimeEncryptDecryptConverter.class)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public String getFileUUID() {
        return fileUUID;
    }

    public void setFileUUID(String fileUUID) {
        this.fileUUID = fileUUID;
    }

    public String getFileType() {
        return fileType;
    }

    public void setFileType(String fileType) {
        this.fileType = fileType;
    }

    public Long getFileSize() {
        return fileSize;
    }

    public void setFileSize(Long fileSize) {
        this.fileSize = fileSize;
    }

    public String getIv() {
        return iv;
    }

    public void setIv(String iv) {
        this.iv = iv;
    }

    public String getEncryptionVersion() {
        return encryptionVersion;
    }

    public void setEncryptionVersion(String encryptionVersion) {
        this.encryptionVersion = encryptionVersion;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
