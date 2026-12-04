package com.visionguard.backend.service;

import com.visionguard.backend.dto.InspectionImage;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@Transactional(propagation = Propagation.NEVER)
public class SupabaseStorageService {
    private final RestClient client;
    private final String bucket;

    public SupabaseStorageService(@Qualifier("supabaseStorageRestClient") RestClient client,
                                  @Value("${supabase.storage.bucket:inspection-images}") String bucket) {
        if (bucket.isBlank() || bucket.contains("/") || bucket.contains("\\")) {
            throw new IllegalStateException("El nombre del bucket de Supabase Storage no es válido.");
        }
        this.client = client;
        this.bucket = bucket;
    }

    /** Recibe la misma imagen que ya validó ImageValidationService; no la recodifica. */
    public String upload(ImageValidationService.ValidatedImage image) {
        String extension = switch (image.contentType()) {
            case "image/jpeg" -> ".jpg";
            case "image/png" -> ".png";
            default -> throw new IllegalArgumentException("La imagen debe estar validada como JPG o PNG.");
        };
        String imagePath = UUID.randomUUID() + extension;
        try {
            return client.post().uri("/object/{bucket}/{path}", bucket, imagePath)
                    .contentType(MediaType.parseMediaType(image.contentType()))
                    .header("x-upsert", "false")
                    .body(image.bytes())
                    .exchange((request, response) -> {
                        if (!response.getStatusCode().is2xxSuccessful()) {
                            throw storageError(response.getStatusCode().value());
                        }
                        // La ruta se genera localmente; nunca se confía en una ruta del cuerpo del proveedor.
                        return imagePath;
                    });
        } catch (ResourceAccessException ex) {
            throw connectionError(ex);
        } catch (RestClientException ex) {
            throw providerError();
        }
    }

    /** Borra solo la ruta exacta que generó esta aplicación, dentro del bucket configurado. */
    public void delete(String imagePath) {
        if (imagePath == null || !imagePath.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.(jpg|png)")) {
            throw new IllegalArgumentException("La ruta de la fotografía no es válida.");
        }
        try {
            client.method(HttpMethod.DELETE).uri("/object/{bucket}", bucket)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("prefixes", List.of(imagePath)))
                    .exchange((request, response) -> {
                        if (!response.getStatusCode().is2xxSuccessful()) {
                            throw storageError(response.getStatusCode().value());
                        }
                        return null;
                    });
        } catch (ResourceAccessException ex) {
            throw connectionError(ex);
        } catch (RestClientException ex) {
            throw providerError();
        }
    }

    /** Descarga autenticada: solo recibe la ruta recuperada por el servicio de consulta. */
    public InspectionImage download(String imagePath) {
        if (imagePath == null || !imagePath.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.(jpg|png)")) {
            throw new InspectionException(HttpStatus.BAD_GATEWAY, "INVALID_STORED_IMAGE_PATH",
                    "La ruta almacenada de la fotografía no es válida.");
        }
        try {
            return client.get().uri("/object/authenticated/{bucket}/{path}", bucket, imagePath)
                    .exchange((request, response) -> {
                        if (response.getStatusCode().value() == 404) {
                            throw new InspectionException(HttpStatus.NOT_FOUND, "IMAGE_NOT_FOUND", "La fotografía no existe en Storage.");
                        }
                        if (!response.getStatusCode().is2xxSuccessful()) {
                            throw storageError(response.getStatusCode().value());
                        }
                        String type = response.getHeaders().getFirst("Content-Type");
                        String normalized = type == null ? "" : type.split(";", 2)[0].strip().toLowerCase(java.util.Locale.ROOT);
                        if (!List.of("image/jpeg", "image/png").contains(normalized)) {
                            throw invalidDownload();
                        }
                        byte[] bytes = response.getBody().readNBytes(ImageValidationService.MAX_IMAGE_BYTES + 1);
                        if (bytes.length == 0 || bytes.length > ImageValidationService.MAX_IMAGE_BYTES
                                || !matchesImageSignature(bytes, normalized)) {
                            throw invalidDownload();
                        }
                        return new InspectionImage(bytes, normalized);
                    });
        } catch (ResourceAccessException ex) {
            throw connectionError(ex);
        } catch (RestClientException ex) {
            throw providerError();
        }
    }

    private boolean matchesImageSignature(byte[] bytes, String type) {
        if (type.equals("image/jpeg")) {
            return bytes.length >= 3 && bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xd8 && bytes[2] == (byte) 0xff;
        }
        return bytes.length >= 8 && bytes[0] == (byte) 0x89 && bytes[1] == 'P' && bytes[2] == 'N'
                && bytes[3] == 'G' && bytes[4] == 13 && bytes[5] == 10 && bytes[6] == 26 && bytes[7] == 10;
    }

    private InspectionException invalidDownload() {
        return new InspectionException(HttpStatus.BAD_GATEWAY, "STORAGE_INVALID_IMAGE", "Storage devolvió una fotografía inválida.");
    }

    private InspectionException storageError(int status) {
        return switch (status) {
            case 401, 403 -> new InspectionException(HttpStatus.BAD_GATEWAY, "STORAGE_ACCESS_DENIED",
                    "Supabase Storage rechazó el acceso del servidor.");
            case 408, 504 -> new InspectionException(HttpStatus.GATEWAY_TIMEOUT, "STORAGE_TIMEOUT",
                    "Supabase Storage tardó demasiado en responder.");
            case 429 -> new InspectionException(HttpStatus.TOO_MANY_REQUESTS, "STORAGE_RATE_LIMITED",
                    "Supabase Storage alcanzó su límite de solicitudes. Inténtalo más tarde.");
            case 413 -> new InspectionException(HttpStatus.CONTENT_TOO_LARGE, "STORAGE_IMAGE_TOO_LARGE",
                    "La fotografía supera el límite admitido por el bucket.");
            case 409 -> new InspectionException(HttpStatus.BAD_GATEWAY, "STORAGE_OBJECT_CONFLICT",
                    "La ruta de la fotografía ya existe y no se sobrescribió.");
            default -> providerError();
        };
    }

    private InspectionException connectionError(ResourceAccessException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException) {
                return new InspectionException(HttpStatus.GATEWAY_TIMEOUT, "STORAGE_TIMEOUT",
                        "Supabase Storage tardó demasiado en responder.");
            }
        }
        return new InspectionException(HttpStatus.SERVICE_UNAVAILABLE, "STORAGE_CONNECTION_ERROR",
                "No se pudo conectar con Supabase Storage.");
    }

    private InspectionException providerError() {
        return new InspectionException(HttpStatus.BAD_GATEWAY, "STORAGE_PROVIDER_ERROR",
                "Supabase Storage no pudo completar la operación.");
    }
}
