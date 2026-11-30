package com.strangequark.fileservice.servicetests;

import com.strangequark.fileservice.collection.Collection;
import com.strangequark.fileservice.collection.CollectionRepository;
import com.strangequark.fileservice.file.FileService;
import com.strangequark.fileservice.collectionuser.CollectionUser;
import com.strangequark.fileservice.collectionuser.CollectionUserRequest;
import com.strangequark.fileservice.collectionuser.CollectionUserRole;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;

public class FileServiceErrorResponseTest extends BaseServiceTest {
    @Test
    void readerCannotModifyFilesTest() {
        CollectionUser reader = collectionUserRepository.findByUserIdAndCollectionId(testUserId, collection.getId()).orElseThrow();
        reader.setRole(CollectionUserRole.READ);
        collectionUserRepository.save(reader);
        MockMultipartFile upload = new MockMultipartFile("file", "reader.txt", "text/plain", "Reader upload".getBytes());

        List<ResponseEntity<?>> responses = List.of(
                fileService.uploadFile(upload, collectionName),
                fileService.uploadFile(mockMultipartFile, collectionName),
                fileService.deleteFile(collectionName, fileName),
                fileService.deleteCollection(collectionName)
        );

        for(ResponseEntity<?> response : responses)
            Assertions.assertEquals(403, response.getStatusCode().value());

        Assertions.assertTrue(metadataRepository.findByCollectionIdAndFileName(collection.getId(), fileName).isPresent());
        Assertions.assertTrue(metadataRepository.findByCollectionIdAndFileName(collection.getId(), "reader.txt").isEmpty());
        Assertions.assertTrue(collectionRepository.findByName(collectionName).isPresent());
    }

    @Test
    void outsiderCannotReadCollectionTest() {
        when(jwtUtility.extractId()).thenReturn(UUID.randomUUID().toString());

        List<ResponseEntity<?>> responses = List.of(
                fileService.getAllFiles(collectionName),
                fileService.downloadFile(collectionName, fileName),
                fileService.downloadAllFiles(collectionName),
                fileService.streamFile(collectionName, fileName, null),
                fileService.getCurrentUserRole(collectionName),
                fileService.getUsersByCollection(collectionName)
        );

        for(ResponseEntity<?> response : responses)
            Assertions.assertEquals(403, response.getStatusCode().value());
    }

    @Test
    void missingCollectionsReturnNotFoundTest() {
        String missingCollection = "missing_" + UUID.randomUUID();

        List<ResponseEntity<?>> responses = List.of(
                fileService.getAllFiles(missingCollection),
                fileService.deleteFile(missingCollection, fileName),
                fileService.downloadFile(missingCollection, fileName),
                fileService.downloadAllFiles(missingCollection),
                fileService.streamFile(missingCollection, fileName, null),
                fileService.uploadFile(mockMultipartFile, missingCollection),
                fileService.deleteCollection(missingCollection),
                fileService.getCurrentUserRole(missingCollection),
                fileService.getUsersByCollection(missingCollection)
        );

        for(ResponseEntity<?> response : responses)
            Assertions.assertEquals(404, response.getStatusCode().value());
    }

    @Test
    void missingFilesReturnNotFoundTest() {
        List<ResponseEntity<?>> responses = List.of(
                fileService.deleteFile(collectionName, "missing.txt"),
                fileService.downloadFile(collectionName, "missing.txt"),
                fileService.streamFile(collectionName, "missing.txt", null)
        );

        for(ResponseEntity<?> response : responses)
            Assertions.assertEquals(404, response.getStatusCode().value());
    }

    @Test
    void invalidNamesReturnBadRequestTest() {
        MockMultipartFile unnamedFile = new MockMultipartFile("file", "", "text/plain", new byte[0]);
        List<ResponseEntity<?>> responses = List.of(
                fileService.createNewCollection(""),
                fileService.getAllFiles(""),
                fileService.deleteFile(collectionName, ""),
                fileService.downloadFile(collectionName, ""),
                fileService.downloadAllFiles(""),
                fileService.streamFile(collectionName, "", null),
                fileService.uploadFile(unnamedFile, collectionName),
                fileService.deleteCollection(""),
                fileService.getCurrentUserRole(""),
                fileService.getUsersByCollection("")
        );

        for(ResponseEntity<?> response : responses)
            Assertions.assertEquals(400, response.getStatusCode().value());
    }

    @Test
    void unexpectedDatabaseFailuresReturnInternalServerErrorTest() {
        CollectionRepository failedRepository = mock(CollectionRepository.class);
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("Internal database details");
        when(failedRepository.findByName(collectionName)).thenThrow(failure);
        when(failedRepository.findAll()).thenThrow(failure);
        FileService failedService = new FileService(metadataRepository, failedRepository,
                fileDeletionRepository, event -> {}, s3FileStorage);

        List<ResponseEntity<?>> responses = List.of(
                failedService.getAllFiles(collectionName),
                failedService.getAllCollections(),
                failedService.createNewCollection(collectionName),
                failedService.downloadFile(collectionName, fileName),
                failedService.downloadAllFiles(collectionName),
                failedService.streamFile(collectionName, fileName, null)
        );

        for(ResponseEntity<?> response : responses)
            Assertions.assertEquals(500, response.getStatusCode().value());
    }

    @Test
    void bulkPermissionFailureDoesNotRemoveAnyMembershipTest() {
        UUID targetId = UUID.randomUUID();
        Collection protectedCollection = new Collection("protected_" + UUID.randomUUID());
        collectionRepository.save(protectedCollection);
        collectionUserRepository.save(new CollectionUser(collection, targetId, CollectionUserRole.READ));
        collectionUserRepository.save(new CollectionUser(protectedCollection, targetId, CollectionUserRole.READ));
        collectionUserRepository.save(new CollectionUser(protectedCollection, UUID.randomUUID(), CollectionUserRole.OWNER));
        when(authUtility.getUserId("target-user")).thenReturn(targetId.toString());

        ResponseEntity<?> response = fileService.deleteUserFromAllCollections(
                new CollectionUserRequest(collectionName, "target-user", CollectionUserRole.READ));

        Assertions.assertEquals(403, response.getStatusCode().value());
        Assertions.assertTrue(collectionUserRepository.findByUserIdAndCollectionId(targetId, collection.getId()).isPresent());
        Assertions.assertTrue(collectionUserRepository.findByUserIdAndCollectionId(targetId, protectedCollection.getId()).isPresent());
    }

    @Test
    void emptyCollectionDownloadReturnsEmptyZipTest() throws Exception {
        String emptyCollection = "empty_" + UUID.randomUUID();
        Assertions.assertEquals(200, fileService.createNewCollection(emptyCollection).getStatusCode().value());

        ResponseEntity<StreamingResponseBody> response = fileService.downloadAllFiles(emptyCollection);

        Assertions.assertEquals(200, response.getStatusCode().value());
        Assertions.assertNotNull(response.getBody());
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        response.getBody().writeTo(output);
        byte[] zip = output.toByteArray();
        Assertions.assertEquals(22, zip.length);
        Assertions.assertArrayEquals(new byte[]{'P', 'K', 5, 6}, java.util.Arrays.copyOf(zip, 4));
    }

    @Test
    void authLookupFailureReturnsBadGatewayWithoutChangingMembershipTest() {
        when(authUtility.getUserId("unavailable-user")).thenThrow(new ResourceAccessException("Connection refused"));
        CollectionUserRequest request = new CollectionUserRequest(collectionName, "unavailable-user", CollectionUserRole.READ);
        long usersBefore = collectionUserRepository.count();

        List<ResponseEntity<?>> responses = List.of(
                fileService.updateUserRole(request),
                fileService.addUserToCollection(request),
                fileService.deleteUserFromCollection(request),
                fileService.deleteUserFromAllCollections(request)
        );

        for(ResponseEntity<?> response : responses)
            Assertions.assertEquals(502, response.getStatusCode().value());

        Assertions.assertEquals(usersBefore, collectionUserRepository.count());
    }

    @Test
    void missingAuthUserReturnsNotFoundTest() {
        when(authUtility.getUserId("missing-user")).thenThrow(new NoSuchElementException("User not found"));
        CollectionUserRequest request = new CollectionUserRequest(collectionName, "missing-user", CollectionUserRole.READ);

        List<ResponseEntity<?>> responses = List.of(
                fileService.updateUserRole(request),
                fileService.addUserToCollection(request),
                fileService.deleteUserFromCollection(request),
                fileService.deleteUserFromAllCollections(request)
        );

        for(ResponseEntity<?> response : responses)
            Assertions.assertEquals(404, response.getStatusCode().value());
    }
}
