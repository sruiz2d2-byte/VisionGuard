package com.visionguard.backend.service;

import com.visionguard.backend.support.TestImages;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.zip.CRC32;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImageValidationServiceTest {
    private final ImageValidationService service = new ImageValidationService();

    @ParameterizedTest
    @ValueSource(strings = {"png", "jpeg"})
    void acceptsRealImages(String format) throws IOException {
        var file = TestImages.image(format);
        var result = service.validate(file);
        assertThat(result.bytes()).isEqualTo(file.getBytes());
        assertThat(result.contentType()).isEqualTo(file.getContentType());
    }

    @Test
    void rejectsMissingAndEmptyImages() {
        assertInvalid(null, "INVALID_IMAGE");
        assertInvalid(new MockMultipartFile("image", new byte[0]), "INVALID_IMAGE");
    }

    @Test
    void rejectsWrongOrMissingMimeType() throws IOException {
        assertInvalid(new MockMultipartFile("image", "box.gif", "image/gif", TestImages.image("png").getBytes()),
                "UNSUPPORTED_IMAGE_TYPE");
        assertInvalid(new MockMultipartFile("image", "box.png", null, TestImages.image("png").getBytes()),
                "UNSUPPORTED_IMAGE_TYPE");
    }

    @Test
    void rejectsSpoofedMimeTypeAndNonImageData() throws IOException {
        assertInvalid(new MockMultipartFile("image", "box.jpg", "image/jpeg", TestImages.image("png").getBytes()),
                "INVALID_IMAGE");
        assertInvalid(new MockMultipartFile("image", "box.png", "image/png", "not an image".getBytes()),
                "INVALID_IMAGE");
    }

    @Test
    void rejectsTruncatedImage() throws IOException {
        var data = TestImages.image("png").getBytes();
        assertInvalid(new MockMultipartFile("image", "box.png", "image/png", Arrays.copyOf(data, 40)),
                "INVALID_IMAGE");
    }

    @Test
    void rejectsOversizedFile() {
        assertInvalid(new MockMultipartFile("image", "box.png", "image/png",
                new byte[ImageValidationService.MAX_IMAGE_BYTES + 1]), "IMAGE_TOO_LARGE");
    }

    @Test
    void limitsStreamEvenWhenDeclaredSizeIsWrong() {
        var file = new MockMultipartFile("image", "box.png", "image/png",
                new byte[ImageValidationService.MAX_IMAGE_BYTES + 1]) {
            @Override public long getSize() { return 1; }
        };
        assertInvalid(file, "IMAGE_TOO_LARGE");
    }

    @Test
    void rejectsExcessiveDimensionsBeforeDecodingPixels() throws IOException {
        byte[] data = TestImages.image("png").getBytes();
        ByteBuffer.wrap(data).putInt(16, 5000).putInt(20, 5000);
        var crc = new CRC32();
        crc.update(data, 12, 17);
        ByteBuffer.wrap(data).putInt(29, (int) crc.getValue());
        assertInvalid(new MockMultipartFile("image", "box.png", "image/png", data), "INVALID_IMAGE");
    }

    private void assertInvalid(MockMultipartFile file, String code) {
        assertThatThrownBy(() -> service.validate(file)).isInstanceOfSatisfying(InspectionException.class,
                ex -> assertThat(ex.code()).isEqualTo(code));
    }
}
