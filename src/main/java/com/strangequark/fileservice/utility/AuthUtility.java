package com.strangequark.fileservice.utility;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

@Service
public class AuthUtility {
    private static final Logger LOGGER = LoggerFactory.getLogger(AuthUtility.class);

    @Value("${SERVICE_SECRET_FILE}")
    private String SERVICE_SECRET_FILE;

    @Autowired
    private RestTemplate restTemplate;

    public String authenticateServiceAccount() {
        try {
            LOGGER.debug("Attempting to authenticate service account");

            Map<String, String> requestBody = new HashMap<>();
            requestBody.put("clientId", "file");
            requestBody.put("clientPassword", SERVICE_SECRET_FILE);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);

            HttpEntity<Map<String, String>> requestEntity = new HttpEntity<>(requestBody, headers);

            String response = restTemplate.postForObject(
                    "http://auth-service:6001/api/auth/service-account/authenticate",
                    requestEntity,
                    String.class
            );

            if(response == null)
                throw new RestClientException("Auth service returned an empty authentication response");

            response = response.replace("\"", "");
            response = response.replace("}", "");

            if(!response.contains("jwtToken"))
                throw new RestClientException("jwtToken not found in authentication response");

            LOGGER.debug("Service account authentication success");
            return response.substring(response.indexOf("jwtToken:") + 9).trim();
        } catch (RestClientException ex) {
            LOGGER.error("Failed to authenticate service account in auth utility: " + ex.getMessage());
            LOGGER.debug("Stack trace: ", ex);
            throw ex;
        }
    }

    public String getUserId(String username) {
        LOGGER.debug("Attempting to get user id");
        String accessToken = authenticateServiceAccount();

        try {

            Map<String, String> requestBody = new HashMap<>();
            requestBody.put("username", username);

            HttpHeaders headers = new HttpHeaders();
            headers.setBearerAuth(accessToken);
            headers.setContentType(MediaType.APPLICATION_JSON);

            HttpEntity<Map<String, String>> entity = new HttpEntity<>(requestBody, headers);

            ResponseEntity<String> responseEntity = restTemplate.exchange(
                    "http://auth-service:6001/api/auth/user/get-user-id",
                    HttpMethod.POST,
                    entity,
                    String.class
            );

            String response = responseEntity.getBody();

            if(response == null || response.isBlank())
                throw new RestClientException("Auth service returned an empty user id");

            try {
                String userId = UUID.fromString(response.replace("\"", "").trim()).toString();
                LOGGER.debug("User id retrieval success");
                return userId;
            } catch(IllegalArgumentException ex) {
                throw new RestClientException("Auth service returned an invalid user id", ex);
            }
        } catch(HttpClientErrorException.NotFound ex) {
            LOGGER.error("User not found in Auth service: " + ex.getMessage());
            LOGGER.debug("Stack trace: ", ex);
            throw new NoSuchElementException("User not found");
        } catch (RestClientException ex) {
            LOGGER.error("Failed to get user id in auth utility: " + ex.getMessage());
            LOGGER.debug("Stack trace: ", ex);
            throw ex;
        }
    }

    public String getSuperUserId() {
        try {
            LOGGER.debug("Attempting to get super user id");

            String accessToken = authenticateServiceAccount();

            HttpHeaders headers = new HttpHeaders();
            headers.setBearerAuth(accessToken);

            HttpEntity<Void> entity = new HttpEntity<>(headers);

            ResponseEntity<String> responseEntity = restTemplate.exchange(
                    "http://auth-service:6001/api/auth/user/get-super-user-id",
                    HttpMethod.POST,
                    entity,
                    String.class
            );

            String response = responseEntity.getBody();

            if(response == null) {
                LOGGER.error("getSuperUserId response is null");
                return null;
            }

            LOGGER.debug("Super user id retrieval success");
            return response.replace("\"", "").trim();
        } catch(RestClientException ex) {
            LOGGER.error("Failed to get super user id in auth utility: " + ex.getMessage());
            LOGGER.debug("Stack trace: ", ex);
            return null;
        }
    }
}
