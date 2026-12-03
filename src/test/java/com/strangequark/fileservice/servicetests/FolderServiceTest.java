package com.strangequark.fileservice.servicetests;

import com.strangequark.fileservice.folder.FolderRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import java.io.ByteArrayOutputStream;
import java.io.ByteArrayInputStream;
import java.util.*;
import java.util.zip.ZipInputStream;
import static org.junit.jupiter.api.Assertions.*;

public class FolderServiceTest extends BaseServiceTest {
    @Autowired
    private FolderRepository folderRepository;

    @Test
    void nestedFoldersAndZipPreserveContentsTest() throws Exception {
        try {
            assertEquals(200, fileService.createFolder(collectionName, "Photos/Empty").getStatusCode().value());
            assertEquals(200, fileService.createFolder(collectionName, "Photos/Empty").getStatusCode().value());
            byte[] bytes = "Nested file content".getBytes();
            var file = new MockMultipartFile("file", "picture.txt", "text/plain", bytes);
            assertEquals(200, fileService.uploadFile(file, collectionName, "Photos/Holidays/picture.txt").getStatusCode().value());
            assertEquals(200, fileService.uploadFile(file, collectionName, "Other/picture.txt").getStatusCode().value());
            Map<?, ?> listing = (Map<?, ?>) fileService.getFolderContents(collectionName, "Photos").getBody();
            assertEquals(Set.of("Photos/Empty", "Photos/Holidays"), new HashSet<>((List<?>) listing.get("folders")));
            assertEquals(List.of(), listing.get("files"));
            var download = fileService.downloadFile(collectionName, "Photos/Holidays/picture.txt");
            var output = new ByteArrayOutputStream();
            download.getBody().writeTo(output);
            assertArrayEquals(bytes, output.toByteArray());
            output.reset();
            fileService.downloadAllFiles(collectionName).getBody().writeTo(output);
            Map<String, byte[]> entries = new HashMap<>();
            try(var zip = new ZipInputStream(new ByteArrayInputStream(output.toByteArray()))) {
                java.util.zip.ZipEntry entry;
                while((entry = zip.getNextEntry()) != null)
                    entries.put(entry.getName(), zip.readAllBytes());
            }
            assertTrue(entries.containsKey("Photos/Empty/"));
            assertArrayEquals(bytes, entries.get("Photos/Holidays/picture.txt"));
            assertArrayEquals(bytes, entries.get("Other/picture.txt"));
            assertEquals(200, fileService.deleteFolder(collectionName, "Photos").getStatusCode().value());
            assertEquals(404, fileService.downloadFile(collectionName, "Photos/Holidays/picture.txt").getStatusCode().value());
            assertTrue(metadataRepository.findByCollectionIdAndFileName(collection.getId(), "Other/picture.txt").isPresent());
        } finally {
            assertEquals(200, fileService.deleteCollection(collectionName).getStatusCode().value());
        }
        assertTrue(folderRepository.findByCollectionId(collection.getId()).isEmpty());
    }

    @Test
    void invalidPathsAndConflictsDoNotCreateFilesTest() {
        try {
            for(String path : List.of("../bad", "/bad", "a//b", "a/../b", "C:/bad", "a/", "a/./b")) {
                assertEquals(400, fileService.uploadFile(mockMultipartFile, collectionName, path).getStatusCode().value());
                assertEquals(400, fileService.createFolder(collectionName, path).getStatusCode().value());
            }
            assertEquals(409, fileService.createFolder(collectionName, fileName + "/nested").getStatusCode().value());
            assertEquals(200, fileService.createFolder(collectionName, "Empty").getStatusCode().value());
            assertEquals(409, fileService.uploadFile(mockMultipartFile, collectionName, "Empty").getStatusCode().value());
            assertEquals(400, fileService.deleteFolder(collectionName, "").getStatusCode().value());
            assertEquals(404, fileService.getFolderContents(collectionName, "Missing").getStatusCode().value());
        } finally {
            fileService.deleteCollection(collectionName);
        }
    }

    @Test
    void folderPermissionsAndDisabledAuthTest() {
        var user = collectionUserRepository.findByUserIdAndCollectionId(testUserId, collection.getId()).orElseThrow();
        user.setRole(com.strangequark.fileservice.collectionuser.CollectionUserRole.READ);
        collectionUserRepository.save(user);
        assertEquals(200, fileService.getFolderContents(collectionName, "").getStatusCode().value());
        assertEquals(403, fileService.createFolder(collectionName, "Denied").getStatusCode().value());
        assertEquals(403, fileService.deleteFolder(collectionName, "Missing").getStatusCode().value());
        ReflectionTestUtils.setField(fileService, "authserviceIntegration", false);
        try {
            assertEquals(200, fileService.createFolder(collectionName, "Standalone/Empty").getStatusCode().value());
            assertEquals(200, fileService.uploadFile(mockMultipartFile, collectionName, "Standalone/nested.txt").getStatusCode().value());
            assertEquals(200, fileService.deleteCollection(collectionName).getStatusCode().value());
        } finally {
            ReflectionTestUtils.setField(fileService, "authserviceIntegration", true);
        }
    }
    @Test
    void downloadFolderIncludesItsTreeAndExcludesSiblingsTest() throws Exception {
        try {
            assertEquals(200, fileService.createFolder(collectionName, "Projects/MSINIT/Empty").getStatusCode().value());
            assertEquals(200, fileService.uploadFile(mockMultipartFile, collectionName, "Projects/MSINIT/Sub/readme.txt").getStatusCode().value());
            assertEquals(200, fileService.uploadFile(mockMultipartFile, collectionName, "Projects/Other/readme.txt").getStatusCode().value());
            var response = fileService.downloadAllFiles(collectionName, "Projects/MSINIT");
            assertEquals(200, response.getStatusCode().value());
            assertTrue(response.getHeaders().getFirst("Content-Disposition").contains("MSINIT.zip"));
            var output = new ByteArrayOutputStream();
            response.getBody().writeTo(output);
            Map<String, byte[]> entries = new HashMap<>();
            try(var zip = new ZipInputStream(new ByteArrayInputStream(output.toByteArray()))) {
                java.util.zip.ZipEntry entry;
                while((entry = zip.getNextEntry()) != null)
                    entries.put(entry.getName(), zip.readAllBytes());
            }
            assertEquals(Set.of("MSINIT/", "MSINIT/Empty/", "MSINIT/Sub/", "MSINIT/Sub/readme.txt"), entries.keySet());
            assertArrayEquals(mockMultipartFile.getBytes(), entries.get("MSINIT/Sub/readme.txt"));
        } finally {
            fileService.deleteCollection(collectionName);
        }
    }

    @Test
    void emptyFolderDownloadAndReadPermissionsTest() throws Exception {
        try {
            assertEquals(200, fileService.createFolder(collectionName, "Parent/Empty").getStatusCode().value());
            var user = collectionUserRepository.findByUserIdAndCollectionId(testUserId, collection.getId()).orElseThrow();
            user.setRole(com.strangequark.fileservice.collectionuser.CollectionUserRole.READ);
            collectionUserRepository.save(user);
            var response = fileService.downloadAllFiles(collectionName, "Parent/Empty");
            assertEquals(200, response.getStatusCode().value());
            var output = new ByteArrayOutputStream();
            response.getBody().writeTo(output);
            try(var zip = new ZipInputStream(new ByteArrayInputStream(output.toByteArray()))) {
                assertEquals("Empty/", zip.getNextEntry().getName());
                assertNull(zip.getNextEntry());
            }
            assertEquals(404, fileService.downloadAllFiles(collectionName, "Missing").getStatusCode().value());
            assertEquals(400, fileService.downloadAllFiles(collectionName, "../bad").getStatusCode().value());
            org.mockito.Mockito.when(jwtUtility.extractId()).thenReturn(UUID.randomUUID().toString());
            assertEquals(403, fileService.downloadAllFiles(collectionName, "Parent/Empty").getStatusCode().value());
            ReflectionTestUtils.setField(fileService, "authserviceIntegration", false);
            assertEquals(200, fileService.downloadAllFiles(collectionName, "Parent/Empty").getStatusCode().value());
        } finally {
            ReflectionTestUtils.setField(fileService, "authserviceIntegration", false);
            fileService.deleteCollection(collectionName);
            ReflectionTestUtils.setField(fileService, "authserviceIntegration", true);
        }
    }
}
