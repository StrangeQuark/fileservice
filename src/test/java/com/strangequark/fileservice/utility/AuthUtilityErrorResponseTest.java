package com.strangequark.fileservice.utility;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class AuthUtilityErrorResponseTest {
    @Mock
    private RestTemplate restTemplate;
    private AuthUtility authUtility;
    private final String authenticationUrl = "http://auth-service:6001/api/auth/service-account/authenticate";
    private final String userUrl = "http://auth-service:6001/api/auth/user/get-user-id";

    @BeforeEach
    void setup() {
        authUtility = new AuthUtility();
        ReflectionTestUtils.setField(authUtility, "restTemplate", restTemplate);
        ReflectionTestUtils.setField(authUtility, "SERVICE_SECRET_FILE", "test-secret");
    }

    @Test
    void authenticationFailureIsNotReportedAsMissingUserTest() {
        RestClientException failure = HttpClientErrorException.create(HttpStatus.NOT_FOUND,
                "Authentication endpoint unavailable", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);
        when(restTemplate.postForObject(eq(authenticationUrl), any(HttpEntity.class), eq(String.class))).thenThrow(failure);

        assertSame(failure, assertThrows(RestClientException.class, () -> authUtility.getUserId("test-user")));
        verify(restTemplate).postForObject(eq(authenticationUrl), any(HttpEntity.class), eq(String.class));
        verifyNoMoreInteractions(restTemplate);
    }

    @Test
    void missingUserReturnsNotFoundTest() {
        when(restTemplate.postForObject(eq(authenticationUrl), any(HttpEntity.class), eq(String.class)))
                .thenReturn("{\"jwtToken\":\"test-token\"}");
        when(restTemplate.exchange(eq(userUrl), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND, "User not found",
                        HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8));

        assertThrows(NoSuchElementException.class, () -> authUtility.getUserId("missing-user"));
    }

    @Test
    void invalidUserIdResponseThrowsUpstreamFailureTest() {
        when(restTemplate.postForObject(eq(authenticationUrl), any(HttpEntity.class), eq(String.class)))
                .thenReturn("{\"jwtToken\":\"test-token\"}");
        for(String response : new String[]{null, "", "invalid-user-id"}) {
            when(restTemplate.exchange(eq(userUrl), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                    .thenReturn(ResponseEntity.ok(response));

            assertThrows(RestClientException.class, () -> authUtility.getUserId("test-user"));
        }
    }

    @Test
    void startupSuperUserLookupRemainsTolerantOfAuthOutageTest() {
        when(restTemplate.postForObject(eq(authenticationUrl), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new ResourceAccessException("Connection refused"));

        assertNull(authUtility.getSuperUserId());
    }
}
