package com.visionguard.backend.service;

import com.visionguard.backend.support.TestImages;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class SupabaseStorageServiceTest {
    private static final String PATH = "dd696f27-0263-4b5a-9002-e12fbd17cac1.png";
    private MockRestServiceServer server;
    private SupabaseStorageService storage;

    @BeforeEach
    void setUp() {
        var builder = new SupabaseStorageConfiguration().supabaseStorageRestClient(
                "https://supabase.test/", "unit-test-secret", "10s", "60s").mutate();
        server = MockRestServiceServer.bindTo(builder).build();
        storage = new SupabaseStorageService(builder.build(), "inspection-images");
    }

    @AfterEach void verifyRequests() { server.verify(); }

    @ParameterizedTest
    @ValueSource(strings = {"png", "jpeg"})
    void uploadsOriginalBytesWithUuidActualFormatAndApikeyOnly(String format) throws IOException {
        var original = TestImages.image(format);
        // El nombre del usuario no decide el nombre ni la extensión en Storage.
        var file = new MockMultipartFile("image", "original-wrong-extension.exe",
                original.getContentType(), original.getBytes());
        var image = new ImageValidationService().validate(file);
        String extension = format.equals("png") ? "png" : "jpg";
        server.expect(request -> assertThat(request.getURI().getPath())
                        .matches("/storage/v1/object/inspection-images/[0-9a-f-]{36}\\." + extension))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("apikey", "unit-test-secret"))
                .andExpect(headerDoesNotExist(HttpHeaders.AUTHORIZATION))
                .andExpect(header("x-upsert", "false"))
                .andExpect(content().contentType(image.contentType()))
                .andExpect(content().bytes(original.getBytes()))
                .andRespond(withSuccess("{\"Key\":\"provider-path-is-not-used\"}", MediaType.APPLICATION_JSON));
        String path = storage.upload(image);
        assertThat(path).matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\\." + extension)
                .doesNotContain("original", "inspection-images/", "https:", "provider-path");
    }

    @Test
    void repeatedUploadsAlwaysGenerateDifferentPathsWithoutUpsert() throws IOException {
        var image = new ImageValidationService().validate(TestImages.image("png"));
        server.expect(ExpectedCount.times(2), request -> assertThat(request.getURI().getPath())
                        .startsWith("/storage/v1/object/inspection-images/"))
                .andExpect(method(HttpMethod.POST)).andExpect(header("x-upsert", "false"))
                .andRespond(withStatus(HttpStatus.CREATED));
        String first = storage.upload(image);
        String second = storage.upload(image);
        assertThat(first).isNotEqualTo(second);
    }

    @ParameterizedTest
    @CsvSource({"401,STORAGE_ACCESS_DENIED,502", "403,STORAGE_ACCESS_DENIED,502",
            "408,STORAGE_TIMEOUT,504", "504,STORAGE_TIMEOUT,504", "429,STORAGE_RATE_LIMITED,429",
            "413,STORAGE_IMAGE_TOO_LARGE,413", "409,STORAGE_OBJECT_CONFLICT,502",
            "400,STORAGE_PROVIDER_ERROR,502", "404,STORAGE_PROVIDER_ERROR,502",
            "500,STORAGE_PROVIDER_ERROR,502", "503,STORAGE_PROVIDER_ERROR,502",
            "302,STORAGE_PROVIDER_ERROR,502"})
    void sanitizesUploadErrorsAndDoesNotRetryOrDeleteExistingObjects(int status, String code, int downstream)
            throws IOException {
        server.expect(request -> assertThat(request.getURI().getPath())
                        .startsWith("/storage/v1/object/inspection-images/"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.valueOf(status)).body("private-provider-details unit-test-secret"));
        assertError(() -> storage.upload(new ImageValidationService().validate(TestImages.image("png"))),
                code, downstream);
    }

    @Test
    void deletesOnlyExactGeneratedPathUsingDeletePrefixesAndApikeyOnly() {
        server.expect(requestTo("https://supabase.test/storage/v1/object/inspection-images"))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(header("apikey", "unit-test-secret"))
                .andExpect(headerDoesNotExist(HttpHeaders.AUTHORIZATION))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(content().json("{\"prefixes\":[\"" + PATH + "\"]}"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        storage.delete(PATH);
    }

    @ParameterizedTest
    @ValueSource(strings = {"../other-file.png", "folder/file.png", "", "https://other.test/file.png",
            "dd696f27-0263-4b5a-9002-e12fbd17cac1.gif", "inspection-images/" + PATH})
    void rejectsUnexpectedDeletionPathsWithoutMakingRequests(String path) {
        assertThatThrownBy(() -> storage.delete(path)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNullDeletionPathWithoutMakingRequests() {
        assertThatThrownBy(() -> storage.delete(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void reportsCleanupHttpFailureWithoutProviderBody() {
        server.expect(requestTo("https://supabase.test/storage/v1/object/inspection-images"))
                .andExpect(method(HttpMethod.DELETE))
                .andRespond(withServerError().body("private-provider-details unit-test-secret"));
        assertError(() -> storage.delete(PATH), "STORAGE_PROVIDER_ERROR", 502);
    }

    @ParameterizedTest
    @ValueSource(strings = {"png", "jpeg"})
    void downloadsOriginalBytesWithApikeyAndCorrectMediaType(String format) throws IOException {
        var file = TestImages.image(format);
        server.expect(requestTo("https://supabase.test/storage/v1/object/authenticated/inspection-images/" + PATH))
                .andExpect(method(HttpMethod.GET)).andExpect(header("apikey", "unit-test-secret"))
                .andExpect(headerDoesNotExist(HttpHeaders.AUTHORIZATION))
                .andRespond(withSuccess(file.getBytes(), MediaType.parseMediaType(file.getContentType())));
        var image = storage.download(PATH);
        assertThat(image.bytes()).isEqualTo(file.getBytes());
        assertThat(image.contentType()).isEqualTo(file.getContentType());
    }

    @ParameterizedTest
    @CsvSource({"404,IMAGE_NOT_FOUND,404", "401,STORAGE_ACCESS_DENIED,502", "403,STORAGE_ACCESS_DENIED,502",
            "429,STORAGE_RATE_LIMITED,429", "500,STORAGE_PROVIDER_ERROR,502", "504,STORAGE_TIMEOUT,504"})
    void mapsDownloadProviderErrors(int status, String code, int downstream) {
        server.expect(requestTo("https://supabase.test/storage/v1/object/authenticated/inspection-images/" + PATH))
                .andRespond(withStatus(HttpStatus.valueOf(status)).body("private-provider-details unit-test-secret"));
        assertError(() -> storage.download(PATH), code, downstream);
    }

    @Test
    void rejectsArbitraryStoredPathsWithoutCallingProvider() {
        assertError(() -> storage.download("../other.png"), "INVALID_STORED_IMAGE_PATH", 502);
        assertError(() -> storage.download(null), "INVALID_STORED_IMAGE_PATH", 502);
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/html", "application/octet-stream", "image/svg+xml", "image/jpeg", "image/png"})
    void rejectsUnexpectedOrForgedImageContent(String contentType) {
        server.expect(request -> { }).andRespond(withSuccess("private-provider-details", MediaType.parseMediaType(contentType)));
        assertError(() -> storage.download(PATH), "STORAGE_INVALID_IMAGE", 502);
    }

    @Test
    void limitsDownloadedBytesAndRejectsEmptyImages() {
        server.expect(request -> { }).andRespond(withSuccess(new byte[ImageValidationService.MAX_IMAGE_BYTES + 1], MediaType.IMAGE_PNG));
        server.expect(request -> { }).andRespond(withSuccess(new byte[0], MediaType.IMAGE_PNG));
        assertError(() -> storage.download(PATH), "STORAGE_INVALID_IMAGE", 502);
        assertError(() -> storage.download(PATH), "STORAGE_INVALID_IMAGE", 502);
    }

    @ParameterizedTest
    @ValueSource(strings = {"upload", "delete", "download"})
    void mapsConnectionFailures(String operation) {
        server.expect(request -> { }).andRespond(withException(new IOException("private-provider-details")));
        assertError(() -> perform(operation), "STORAGE_CONNECTION_ERROR", 503);
    }

    @ParameterizedTest
    @CsvSource({"upload,socket", "delete,socket", "upload,http", "delete,http", "download,socket", "download,http"})
    void mapsSocketAndJdkTimeouts(String operation, String type) {
        IOException timeout = type.equals("socket") ? new SocketTimeoutException("private-provider-details")
                : new HttpTimeoutException("private-provider-details");
        server.expect(request -> { }).andRespond(withException(timeout));
        assertError(() -> perform(operation), "STORAGE_TIMEOUT", 504);
    }

    private void perform(String operation) throws IOException {
        if (operation.equals("delete")) {
            storage.delete(PATH);
        } else if (operation.equals("download")) {
            storage.download(PATH);
        } else {
            storage.upload(new ImageValidationService().validate(TestImages.image("png")));
        }
    }

    private void assertError(org.assertj.core.api.ThrowableAssert.ThrowingCallable action, String code, int status) {
        assertThatThrownBy(action).isInstanceOfSatisfying(InspectionException.class, ex -> {
            assertThat(ex.code()).isEqualTo(code);
            assertThat(ex.status().value()).isEqualTo(status);
            assertThat(ex.getMessage()).doesNotContain("private-provider-details", "unit-test-secret");
            assertThat(ex.getCause()).isNull();
        });
    }
}
