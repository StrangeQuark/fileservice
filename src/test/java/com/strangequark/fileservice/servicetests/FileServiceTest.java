package com.strangequark.fileservice.servicetests;

import com.strangequark.fileservice.collection.Collection;
import com.strangequark.fileservice.collectionuser.CollectionUser;
import com.strangequark.fileservice.collectionuser.CollectionUserRequest;
import com.strangequark.fileservice.collectionuser.CollectionUserRole;
import com.strangequark.fileservice.metadata.Metadata;
import com.strangequark.fileservice.response.UploadResponse;
import com.strangequark.fileservice.storage.S3FileStorage;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

public class FileServiceTest extends BaseServiceTest {
    @MockitoSpyBean
    private S3FileStorage s3FileStorage;

    @Test
    void getAllFilesTest() {
        LOGGER.info("Begin getAllFilesTest");

        ResponseEntity<?> response = fileService.getAllFiles(collectionName);

        Assertions.assertEquals(200, response.getStatusCode().value());
    }

    @Test
    void deleteFileTest() throws Exception {
        LOGGER.info("Begin deleteFileTest");

        Metadata metadata = metadataRepository.findByCollectionIdAndFileName(collection.getId(), fileName).get();
        ResponseEntity<?> response = fileService.deleteFile(collectionName, fileName);

        Assertions.assertEquals(200, response.getStatusCode().value());
        Assertions.assertTrue(metadataRepository.findByCollectionIdAndFileName(collection.getId(), fileName).isEmpty());
        Assertions.assertFalse(s3FileStorage.exists(metadata.getFileUUID()));
        Assertions.assertEquals(0, fileDeletionRepository.count());
    }

    @Test
    void failedFileDeletionIsRetriedTest() throws Exception {
        Metadata metadata = metadataRepository.findByCollectionIdAndFileName(collection.getId(), fileName).get();
        metadata.setFileUUID("failedDelete");
        metadataRepository.saveAndFlush(metadata);
        doThrow(new RuntimeException("Failed to delete file"))
                .doCallRealMethod()
                .when(s3FileStorage).delete("failedDelete");

        ResponseEntity<?> response = fileService.deleteFile(collectionName, fileName);

        Assertions.assertEquals(200, response.getStatusCode().value());
        Assertions.assertEquals(1, fileDeletionRepository.count());

        fileService.reconcileFiles();

        Assertions.assertEquals(0, fileDeletionRepository.count());
    }

    @Test
    void reconcileFilesDeletesOrphanedFileTest() throws Exception {
        Path temporaryFile = s3FileStorage.createTemporaryFile();
        Files.writeString(temporaryFile, "orphaned data");
        s3FileStorage.store("orphanedFile.tmp", temporaryFile);
        Files.deleteIfExists(temporaryFile);

        fileService.reconcileFiles();

        Assertions.assertFalse(s3FileStorage.exists("orphanedFile.tmp"));
    }

    @Test
    void reconcileFilesReportsMissingPhysicalFileTest() throws Exception {
        Metadata metadata = metadataRepository.findByCollectionIdAndFileName(collection.getId(), fileName).get();

        s3FileStorage.delete(metadata.getFileUUID());
        fileService.reconcileFiles();

        Assertions.assertTrue(metadataRepository
                .findByCollectionIdAndFileName(collection.getId(), fileName)
                .isPresent());
    }

    @Test
    void downloadFileTest() throws Exception {
        LOGGER.info("Begin downloadFileTest");

        Metadata metadata = metadataRepository.findByCollectionIdAndFileName(collection.getId(), fileName).get();
        try(InputStream inputStream = s3FileStorage.read(metadata.getFileUUID())) {
            Assertions.assertEquals(metadata.getFileSize() + 16, inputStream.readAllBytes().length);
        }

        ResponseEntity<StreamingResponseBody> response = fileService.downloadFile(collectionName, fileName);

        Assertions.assertEquals(200, response.getStatusCode().value());

        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        response.getBody().writeTo(outputStream);
        Assertions.assertEquals("Test file data", outputStream.toString(StandardCharsets.UTF_8));
    }

    @Test
    void downloadAllFilesTest() throws Exception {
        LOGGER.info("Begin downloadAllFilesTest");

        ResponseEntity<StreamingResponseBody> response = fileService.downloadAllFiles(collectionName);

        Assertions.assertEquals(200, response.getStatusCode().value());

        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        response.getBody().writeTo(outputStream);

        try(ZipInputStream zipInputStream = new ZipInputStream(
                new ByteArrayInputStream(outputStream.toByteArray())
        )) {
            ZipEntry entry = zipInputStream.getNextEntry();

            Assertions.assertNotNull(entry);
            Assertions.assertEquals(fileName, entry.getName());
            Assertions.assertEquals("Test file data",
                    new String(zipInputStream.readAllBytes(), StandardCharsets.UTF_8));
            Assertions.assertNull(zipInputStream.getNextEntry());
        }
    }

    @Test
    void downloadAllFilesRejectsUnsafeFileNameTest() {
        Metadata metadata = metadataRepository.findByCollectionIdAndFileName(collection.getId(), fileName).get();
        metadata.setFileName("../test.txt");
        metadataRepository.save(metadata);

        ResponseEntity<?> response = fileService.downloadAllFiles(collectionName);

        Assertions.assertEquals(500, response.getStatusCode().value());
    }

    @Test
    void downloadAllFilesHandlesMatchingFileNamesTest() throws Exception {
        Metadata metadata = metadataRepository.findByCollectionIdAndFileName(collection.getId(), fileName).get();
        metadata.setFileName("folder-one/file.txt");
        metadataRepository.save(metadata);

        metadataRepository.save(new Metadata(
                collection,
                "folder-two/file.txt",
                metadata.getFileUUID(),
                metadata.getFileType(),
                metadata.getFileSize(),
                metadata.getIv(),
                metadata.getEncryptionVersion()
        ));

        ResponseEntity<StreamingResponseBody> response = fileService.downloadAllFiles(collectionName);
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        response.getBody().writeTo(outputStream);

        List<String> fileNames = new ArrayList<>();
        try(ZipInputStream zipInputStream = new ZipInputStream(
                new ByteArrayInputStream(outputStream.toByteArray())
        )) {
            ZipEntry entry;
            while((entry = zipInputStream.getNextEntry()) != null)
                fileNames.add(entry.getName());
        }

        Assertions.assertTrue(fileNames.contains("folder-one/file.txt"));
        Assertions.assertTrue(fileNames.contains("folder-two/file.txt"));
    }

    @Test
    void downloadAllFilesFailsWhenFileCannotBeReadTest() throws Exception {
        Metadata metadata = metadataRepository.findByCollectionIdAndFileName(collection.getId(), fileName).get();
        ResponseEntity<StreamingResponseBody> response = fileService.downloadAllFiles(collectionName);

        s3FileStorage.delete(metadata.getFileUUID());

        Assertions.assertThrows(IOException.class,
                () -> response.getBody().writeTo(new ByteArrayOutputStream()));
    }

    @Test
    void streamFileTest() {
        LOGGER.info("Begin streamFileTest");

        ResponseEntity<?> response = fileService.streamFile(collectionName, fileName, "");

        Assertions.assertEquals(200, response.getStatusCode().value());
        Assertions.assertEquals("Test file data", new String((byte[]) response.getBody(), StandardCharsets.UTF_8));
    }

    @Test
    void streamFileReturns416ForInvalidRangesTest() {
        Metadata metadata = metadataRepository.findByCollectionIdAndFileName(collection.getId(), fileName).get();

        for(String range : List.of("bytes=-", "bytes=999-", "bytes=10-9", "bytes=0-1,4-5", "invalid")) {
            ResponseEntity<?> response = fileService.streamFile(collectionName, fileName, range);

            Assertions.assertEquals(416, response.getStatusCode().value());
            Assertions.assertEquals("bytes */" + metadata.getFileSize(),
                    response.getHeaders().getFirst(HttpHeaders.CONTENT_RANGE));
        }
    }

    @Test
    void streamEmptyFileTest() throws Exception {
        String emptyFileName = "emptyFile.txt";

        try {
            ResponseEntity<?> uploadResponse = fileService.uploadFile(
                    new MockMultipartFile("emptyFile", emptyFileName, "text/plain", new byte[0]),
                    collectionName
            );

            Assertions.assertEquals(200, uploadResponse.getStatusCode().value());

            ResponseEntity<?> response = fileService.streamFile(collectionName, emptyFileName, "");
            Assertions.assertEquals(200, response.getStatusCode().value());
            Assertions.assertEquals(0, ((byte[]) response.getBody()).length);

            response = fileService.streamFile(collectionName, emptyFileName, "bytes=0-");
            Assertions.assertEquals(416, response.getStatusCode().value());
            Assertions.assertEquals("bytes */0",
                    response.getHeaders().getFirst(HttpHeaders.CONTENT_RANGE));
        } finally {
            Metadata metadata = metadataRepository
                    .findByCollectionIdAndFileName(collection.getId(), emptyFileName)
                    .orElse(null);

            if(metadata != null) {
                s3FileStorage.delete(metadata.getFileUUID());
                metadataRepository.delete(metadata);
            }
        }
    }

    @Test
    void streamFileRejectsModifiedEncryptedFileTest() throws Exception {
        Metadata metadata = metadataRepository.findByCollectionIdAndFileName(collection.getId(), fileName).get();
        byte[] encryptedFile;
        try(InputStream inputStream = s3FileStorage.read(metadata.getFileUUID())) {
            encryptedFile = inputStream.readAllBytes();
        }

        encryptedFile[0] ^= 1;
        Path temporaryFile = s3FileStorage.createTemporaryFile();
        Files.write(temporaryFile, encryptedFile);
        s3FileStorage.store(metadata.getFileUUID(), temporaryFile);
        Files.deleteIfExists(temporaryFile);

        ResponseEntity<?> response = fileService.streamFile(collectionName, fileName, "");

        Assertions.assertEquals(500, response.getStatusCode().value());
    }

    @Test
    void streamFileAcrossEncryptionChunkTest() throws Exception {
        String largeFileName = "largeFile.txt";
        byte[] fileContents = new byte[(1024 * 1024) + 10];

        for(int i = 0; i < fileContents.length; i++) {
            fileContents[i] = (byte) (i % 127);
        }

        ResponseEntity<?> uploadResponse = fileService.uploadFile(
                new MockMultipartFile("largeFile", largeFileName, "text/plain", fileContents),
                collectionName
        );

        Assertions.assertEquals(200, uploadResponse.getStatusCode().value());

        Metadata metadata = metadataRepository.findByCollectionIdAndFileName(collection.getId(), largeFileName).get();

        try {
            ResponseEntity<?> response = fileService.streamFile(
                    collectionName,
                    largeFileName,
                    "bytes=1048570-1048585"
            );

            Assertions.assertEquals(206, response.getStatusCode().value());
            Assertions.assertArrayEquals(
                    Arrays.copyOfRange(fileContents, 1048570, 1048586),
                    (byte[]) response.getBody()
            );
        } finally {
            s3FileStorage.delete(metadata.getFileUUID());
            metadataRepository.delete(metadata);
        }
    }

    @Test
    void uploadFileTest() {
        LOGGER.info("Begin uploadFileTest");

        String testFileName = "uploadTestFile.txt";

        ResponseEntity<?> response = fileService.uploadFile(new MockMultipartFile("uploadTestFile",
                testFileName, "text/plain", "Upload test file data".getBytes()), collectionName);

        Assertions.assertEquals(200, response.getStatusCode().value());
        Assertions.assertEquals("File successfully uploaded", ((UploadResponse) response.getBody()).getMessage());

        LOGGER.info("File successfully uploaded");

        //
        // Teardown phase
        //

        Metadata meta = metadataRepository.findByCollectionIdAndFileName(collection.getId(), testFileName)
                .orElseThrow(() -> {
                    LOGGER.error("Unable to find metadata in uploadFileTest teardown phase");
                    return new RuntimeException("Unable to find metadata");
                });

        metadataRepository.delete(meta);

        s3FileStorage.delete(meta.getFileUUID());
        LOGGER.info("uploadFileTest cleanup successful");
    }

    @Test
    void failedUploadDeletesTemporaryFileTest() throws Exception {
        LOGGER.info("Begin failedUploadDeletesTemporaryFileTest");

        long filesBefore = s3FileStorage.list().size();

        MultipartFile failingFile = org.mockito.Mockito.mock(MultipartFile.class);
        org.mockito.Mockito.when(failingFile.getOriginalFilename()).thenReturn("failedUpload.txt");
        org.mockito.Mockito.when(failingFile.getContentType()).thenReturn("text/plain");
        org.mockito.Mockito.when(failingFile.getSize()).thenReturn((long) (1024 * 1024) + 1);
        org.mockito.Mockito.when(failingFile.getInputStream()).thenReturn(new InputStream() {
            private boolean firstRead = true;

            @Override
            public int read() throws IOException {
                throw new IOException("Failed to read upload");
            }

            @Override
            public int read(byte[] bytes, int offset, int length) throws IOException {
                if(firstRead) {
                    firstRead = false;
                    return length;
                }

                throw new IOException("Failed to read upload");
            }
        });

        ResponseEntity<?> response = fileService.uploadFile(failingFile, collectionName);

        Assertions.assertEquals(500, response.getStatusCode().value());
        Assertions.assertTrue(metadataRepository
                .findByCollectionIdAndFileName(collection.getId(), "failedUpload.txt")
                .isEmpty());

        Assertions.assertEquals(filesBefore, s3FileStorage.list().size());
    }

    @Test
    void createNewCollectionTest() {
        LOGGER.info("Begin createNewCollectionTest");

        ResponseEntity<?> response = fileService.createNewCollection("testCollectionName");

        Assertions.assertEquals(200, response.getStatusCode().value());
    }

    @Test
    void getAllCollectionsTest() {
        LOGGER.info("Begin getAllCollectionsTest");

        ResponseEntity<?> response = fileService.getAllCollections();

        Assertions.assertEquals(200, response.getStatusCode().value());
        Assertions.assertEquals(1, ((List<Collection>)response.getBody()).size());
    }

    @Test
    void deleteCollectionTest() {
        LOGGER.info("Begin deleteCollectionTest");

        ResponseEntity<?> response = fileService.deleteCollection(collectionName);

        Assertions.assertEquals(200, response.getStatusCode().value());
        Assertions.assertFalse(collectionRepository.findByName(collectionName).isPresent());
    }
    @Test
    void getCurrentUserRoleTest() {
        LOGGER.info("Begin getCurrentUserRoleTest");

        ResponseEntity<?> response = fileService.getCurrentUserRole(collectionName);

        Assertions.assertEquals(200, response.getStatusCode().value());
        Assertions.assertEquals(CollectionUserRole.OWNER, response.getBody());
    }

    @Test
    void getUsersByCollectionTest() {
        LOGGER.info("Begin getUsersByCollectionTest");

        ResponseEntity<?> response = fileService.getUsersByCollection(collectionName);

        Assertions.assertEquals(200, response.getStatusCode().value());
        Assertions.assertEquals(1, ((List<CollectionUser>)response.getBody()).size());
    }

    @Test
    void getAllRolesTest() {
        LOGGER.info("Begin getAllRolesTest");

        ResponseEntity<?> response = fileService.getAllRoles();
        List<CollectionUserRole> roles = Arrays.asList(((CollectionUserRole[]) response.getBody()));

        Assertions.assertEquals(200, response.getStatusCode().value());
        Assertions.assertTrue(roles.contains(CollectionUserRole.OWNER));
        Assertions.assertTrue(roles.contains(CollectionUserRole.MANAGER));
        Assertions.assertTrue(roles.contains(CollectionUserRole.READ_WRITE));
        Assertions.assertTrue(roles.contains(CollectionUserRole.READ));
    }

    @Test
    void updateUserRoleTest() {
        LOGGER.info("Begin updateUserRoleTest");

        // We must first add a user to the collection
        UUID testUserUUID = UUID.randomUUID();
        CollectionUserRequest request = new CollectionUserRequest(collectionName, "testUser", CollectionUserRole.READ_WRITE);

        when(authUtility.getUserId(request.getUsername())).thenReturn(String.valueOf(testUserUUID));

        ResponseEntity<?> response = fileService.addUserToCollection(request);

        Assertions.assertEquals(200, response.getStatusCode().value());
        Assertions.assertNotNull(collectionUserRepository.findByUserIdAndCollectionId(testUserUUID, collection.getId()));

        // User is added, now let's update their role
        request.setRole(CollectionUserRole.MANAGER);
        response = fileService.updateUserRole(request);

        Assertions.assertEquals(200, response.getStatusCode().value());
        Assertions.assertEquals(CollectionUserRole.MANAGER, collectionUserRepository.findByUserIdAndCollectionId(testUserUUID, collection.getId()).get().getRole());
    }

    @Test
    void addUserToCollectionTest() {
        LOGGER.info("Begin addUserToCollectionTest");

        UUID testUserUUID = UUID.randomUUID();
        CollectionUserRequest request = new CollectionUserRequest(collectionName, "testUser", CollectionUserRole.READ_WRITE);

        when(authUtility.getUserId(request.getUsername())).thenReturn(String.valueOf(testUserUUID));

        ResponseEntity<?> response = fileService.addUserToCollection(request);

        Assertions.assertEquals(200, response.getStatusCode().value());
        Assertions.assertNotNull(collectionUserRepository.findByUserIdAndCollectionId(testUserUUID, collection.getId()));
    }

    @Test
    void deleteUserFromCollectionTest() {
        LOGGER.info("Begin deleteUserFromCollectionTest");

        // We must first add a user to the collection
        UUID testUserUUID = UUID.randomUUID();
        CollectionUserRequest request = new CollectionUserRequest(collectionName, "testUser", CollectionUserRole.READ_WRITE);

        when(authUtility.getUserId(request.getUsername())).thenReturn(String.valueOf(testUserUUID));

        ResponseEntity<?> response = fileService.addUserToCollection(request);

        Assertions.assertEquals(200, response.getStatusCode().value());
        Assertions.assertNotNull(collectionUserRepository.findByUserIdAndCollectionId(testUserUUID, collection.getId()));

        // User is added, now let's delete
        response = fileService.deleteUserFromCollection(request);

        Assertions.assertEquals(200, response.getStatusCode().value());
        Assertions.assertTrue(collectionUserRepository.findByUserIdAndCollectionId(testUserUUID, collection.getId()).isEmpty());
    }

    @Test
    void deleteUserFromAllCollectionsTest() {
        LOGGER.info("Begin deleteUserFromAllCollectionsTest");

        // We must first add a user to the collection
        UUID testUserUUID = UUID.randomUUID();
        CollectionUserRequest request = new CollectionUserRequest(collectionName, "testUser", CollectionUserRole.READ_WRITE);

        when(authUtility.getUserId(request.getUsername())).thenReturn(String.valueOf(testUserUUID));

        ResponseEntity<?> response = fileService.addUserToCollection(request);

        Assertions.assertEquals(200, response.getStatusCode().value());
        Assertions.assertNotNull(collectionUserRepository.findByUserIdAndCollectionId(testUserUUID, collection.getId()));

        // User is added, now let's delete
        response = fileService.deleteUserFromAllCollections(request);

        Assertions.assertEquals(200, response.getStatusCode().value());
        Assertions.assertTrue(collectionUserRepository.findByUserIdAndCollectionId(testUserUUID, collection.getId()).isEmpty());
    }

    @Test
    void deleteOnlyUserFromAllCollectionsTest() {
        LOGGER.info("Begin deleteOnlyUserFromAllCollectionsTest");

        when(authUtility.getUserId("testUser")).thenReturn(testUserId.toString());
        Metadata metadata = metadataRepository.findByCollectionIdAndFileName(collection.getId(), fileName).get();

        ResponseEntity<?> response = fileService.deleteUserFromAllCollections(
                new CollectionUserRequest(collectionName, "testUser", CollectionUserRole.OWNER)
        );

        Assertions.assertEquals(200, response.getStatusCode().value());
        Assertions.assertTrue(collectionRepository.findByName(collectionName).isEmpty());
        Assertions.assertFalse(s3FileStorage.exists(metadata.getFileUUID()));
    }

    @Test
    void deleteUserFromAllCollectionsDoesNotPartiallyDeleteTest() {
        UUID targetUserId = UUID.randomUUID();
        Collection protectedCollection = new Collection("protectedCollection_" + UUID.randomUUID());
        collectionRepository.save(protectedCollection);

        collectionUserRepository.save(new CollectionUser(
                collection,
                targetUserId,
                CollectionUserRole.READ_WRITE
        ));
        collectionUserRepository.save(new CollectionUser(
                protectedCollection,
                testUserId,
                CollectionUserRole.MANAGER
        ));
        collectionUserRepository.save(new CollectionUser(
                protectedCollection,
                targetUserId,
                CollectionUserRole.OWNER
        ));
        collectionUserRepository.save(new CollectionUser(
                protectedCollection,
                UUID.randomUUID(),
                CollectionUserRole.READ_WRITE
        ));

        when(authUtility.getUserId("testUser")).thenReturn(targetUserId.toString());

        ResponseEntity<?> response = fileService.deleteUserFromAllCollections(
                new CollectionUserRequest(collectionName, "testUser", CollectionUserRole.READ_WRITE)
        );

        Assertions.assertEquals(400, response.getStatusCode().value());
        Assertions.assertTrue(collectionUserRepository
                .findByUserIdAndCollectionId(targetUserId, collection.getId())
                .isPresent());
        Assertions.assertTrue(collectionUserRepository
                .findByUserIdAndCollectionId(targetUserId, protectedCollection.getId())
                .isPresent());
        Assertions.assertTrue(collectionRepository.findByName(protectedCollection.getName()).isPresent());
    }
}
