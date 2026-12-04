package com.visionguard.backend.service;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;

@Service
public class ImageValidationService {
    public static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;
    private static final long MAX_PIXELS = 20_000_000;

    public ValidatedImage validate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw invalid("La imagen es obligatoria y no puede estar vacía.");
        }
        if (file.getSize() > MAX_IMAGE_BYTES) {
            throw tooLarge();
        }
        String contentType = file.getContentType();
        if (contentType == null || !Set.of("image/jpeg", "image/png").contains(contentType)) {
            throw new InspectionException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_IMAGE_TYPE",
                    "Solo se admiten imágenes JPG y PNG con su tipo MIME correspondiente.");
        }

        byte[] bytes;
        try (var input = file.getInputStream()) {
            // También limita streams cuyo tamaño declarado sea incorrecto.
            bytes = input.readNBytes(MAX_IMAGE_BYTES + 1);
        } catch (IOException ex) {
            throw invalid("No se pudo leer la imagen.");
        }
        if (bytes.length > MAX_IMAGE_BYTES) {
            throw tooLarge();
        }

        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw invalid("El archivo no contiene una imagen válida.");
            }
            ImageReader reader = readers.next();
            try {
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                String detectedType = switch (format) {
                    case "jpeg", "jpg" -> "image/jpeg";
                    case "png" -> "image/png";
                    default -> "unsupported";
                };
                if (!contentType.equals(detectedType)) {
                    throw invalid("El contenido de la imagen no coincide con el tipo JPG o PNG declarado.");
                }
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || (long) width * height > MAX_PIXELS) {
                    throw invalid("La imagen debe tener entre 1 y 20 millones de píxeles.");
                }
                if (reader.read(0) == null) {
                    throw invalid("La imagen está dañada o incompleta.");
                }
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException ex) {
            throw invalid("La imagen está dañada o incompleta.");
        }
        return new ValidatedImage(bytes, contentType);
    }

    private InspectionException invalid(String message) {
        return new InspectionException(HttpStatus.BAD_REQUEST, "INVALID_IMAGE", message);
    }

    private InspectionException tooLarge() {
        return new InspectionException(HttpStatus.PAYLOAD_TOO_LARGE, "IMAGE_TOO_LARGE",
                "La imagen no puede superar 5 MiB.");
    }

    public record ValidatedImage(byte[] bytes, String contentType) { }
}
