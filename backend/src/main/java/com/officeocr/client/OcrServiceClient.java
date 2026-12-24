package com.officeocr.client;

import com.officeocr.config.AppProperties;
import com.officeocr.dto.InternalOcrDtos.InternalJobResultDto;
import com.officeocr.dto.InternalOcrDtos.InternalJobStatusDto;
import com.officeocr.dto.InternalOcrDtos.InternalReextractResultDto;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.netty.http.client.PrematureCloseException;
import reactor.util.retry.Retry;

@Service
public class OcrServiceClient {

    private final WebClient ocrWebClient;
    private final int maxRetries;
    private final Duration requestTimeout;

    public OcrServiceClient(WebClient ocrWebClient, AppProperties properties) {
        this.ocrWebClient = ocrWebClient;
        this.maxRetries = Math.max(0, properties.ocrService().maxRetries());
        this.requestTimeout = Duration.ofMillis(Math.max(30000L, properties.ocrService().requestTimeoutMs()));
    }

    public record UploadPayload(String filename, byte[] bytes) {}

    public Map<String, Object> checkHealth() {
        try {
            Map<String, Object> res = ocrWebClient.get()
                    .uri("/internal/health")
                    .retrieve()
                    .bodyToMono(new ParameterizedTypeReference<Map<String, Object>>() {})
                    .block(Duration.ofSeconds(5));
            return res != null ? res : Map.of("status", "unknown");
        } catch (Exception ex) {
            return Map.of("status", "unreachable", "error", ex.getMessage());
        }
    }

    public Map<String, Object> getModelStatus() {
        try {
            Map<String, Object> res = ocrWebClient.get()
                    .uri("/internal/models/status")
                    .retrieve()
                    .bodyToMono(new ParameterizedTypeReference<Map<String, Object>>() {})
                    .block(Duration.ofSeconds(5));
            return res != null ? res : Map.of("status", "unknown");
        } catch (Exception ex) {
            return Map.of("status", "unreachable", "error", ex.getMessage());
        }
    }

    public InternalJobStatusDto submitJob(List<UploadPayload> payloads, String idempotencyKey) {
        MultipartBodyBuilder builder = new MultipartBodyBuilder();
        for (UploadPayload p : payloads) {
            builder.part("files", new ByteArrayResource(p.bytes()) {
                @Override
                public String getFilename() {
                    return p.filename();
                }
            });
        }
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            builder.part("idempotency_key", idempotencyKey);
        }

        return ocrWebClient.post()
                .uri("/internal/jobs")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(BodyInserters.fromMultipartData(builder.build()))
                .retrieve()
                .bodyToMono(InternalJobStatusDto.class)
                .retryWhen(Retry.fixedDelay(maxRetries, Duration.ofMillis(400))
                        .filter(err -> !(err instanceof WebClientResponseException wce && wce.getStatusCode().is4xxClientError())))
                .block(requestTimeout);
    }

    public InternalJobStatusDto getJobStatus(String jobId) {
        return ocrWebClient.get()
                .uri("/internal/jobs/{jobId}", jobId)
                .retrieve()
                .bodyToMono(InternalJobStatusDto.class)
                .retryWhen(Retry.backoff(2, Duration.ofMillis(150))
                        .filter(OcrServiceClient::isTransientDisconnect))
                .block(requestTimeout);
    }

    public InternalJobResultDto getJobResult(String jobId) {
        return ocrWebClient.get()
                .uri("/internal/jobs/{jobId}/result", jobId)
                .retrieve()
                .bodyToMono(InternalJobResultDto.class)
                .retryWhen(Retry.backoff(2, Duration.ofMillis(150))
                        .filter(OcrServiceClient::isTransientDisconnect))
                .block(requestTimeout);
    }

    private static boolean isTransientDisconnect(Throwable err) {
        Throwable cur = err;
        while (cur != null) {
            if (cur instanceof PrematureCloseException || cur instanceof WebClientRequestException) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    public InternalJobStatusDto cancelJob(String jobId) {
        return ocrWebClient.post()
                .uri("/internal/jobs/{jobId}/cancel", jobId)
                .retrieve()
                .bodyToMono(InternalJobStatusDto.class)
                .block(Duration.ofSeconds(10));
    }

    public record RenderedPage(byte[] imageBytes, Integer pageWidth, Integer pageHeight) {}

    public RenderedPage renderPage(String filename, byte[] bytes, int pageNumber, double scale) {
        MultipartBodyBuilder builder = new MultipartBodyBuilder();
        builder.part("file", new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return filename;
            }
        });
        builder.part("page_number", String.valueOf(Math.max(1, pageNumber)));
        builder.part("scale", String.format(Locale.ROOT, "%.2f", Math.max(0.8, Math.min(2.5, scale))));

        ResponseEntity<byte[]> resp = ocrWebClient.post()
                .uri("/internal/render-page")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(BodyInserters.fromMultipartData(builder.build()))
                .retrieve()
                .toEntity(byte[].class)
                .block(Duration.ofSeconds(30));

        if (resp == null || resp.getBody() == null) {
            throw new IllegalStateException("OCR service returned empty page render");
        }
        Integer w = parseHeaderInt(resp.getHeaders().getFirst("X-Page-Width"));
        Integer h = parseHeaderInt(resp.getHeaders().getFirst("X-Page-Height"));
        return new RenderedPage(resp.getBody(), w, h);
    }

    public InternalReextractResultDto reextractField(
            String filename,
            byte[] bytes,
            String fieldCode,
            Integer pageNumber,
            List<Double> bbox
    ) {
        MultipartBodyBuilder builder = new MultipartBodyBuilder();
        builder.part("file", new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return filename;
            }
        });
        builder.part("field_code", fieldCode);
        if (pageNumber != null && pageNumber > 0) {
            builder.part("page_number", String.valueOf(pageNumber));
        }
        if (bbox != null && bbox.size() == 4) {
            String bboxStr = bbox.stream()
                    .map(v -> String.format(Locale.ROOT, "%.2f", v))
                    .collect(Collectors.joining(","));
            builder.part("bbox", bboxStr);
        }

        return ocrWebClient.post()
                .uri("/internal/reextract-field")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(BodyInserters.fromMultipartData(builder.build()))
                .retrieve()
                .bodyToMono(InternalReextractResultDto.class)
                .block(requestTimeout);
    }

    public record EmbeddedImageOcrResult(String filename, String text, Double confidence, String ocrEngine, String error) {}

    public EmbeddedImageOcrResult ocrImageBytes(String filename, byte[] bytes) {
        try {
            MultipartBodyBuilder builder = new MultipartBodyBuilder();
            builder.part("file", new ByteArrayResource(bytes) {
                @Override
                public String getFilename() {
                    return filename;
                }
            });
            return ocrWebClient.post()
                    .uri("/internal/ocr-image")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(BodyInserters.fromMultipartData(builder.build()))
                    .retrieve()
                    .bodyToMono(EmbeddedImageOcrResult.class)
                    .block(Duration.ofSeconds(30));
        } catch (Exception ex) {
            return new EmbeddedImageOcrResult(filename, "", null, "unavailable", ex.getMessage());
        }
    }

    private Integer parseHeaderInt(String val) {
        if (val == null || val.isBlank()) return null;
        try {
            return Integer.parseInt(val.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
