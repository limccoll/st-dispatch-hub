package de.campusshop.dispatch.repository;

import de.campusshop.dispatch.config.DispatchProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * S3 archive with a mocked {@link S3Client} (same idea as the week 9 S3RawOrderStorageTest), so
 * no LocalStack needed.
 */
@ExtendWith(MockitoExtension.class)
class S3ManifestArchiveTest {

    @Mock
    S3Client s3;

    private static final String KEY = "manifests/car-1/ref-1.json";
    // odd spacing + unknown field, must come back byte for byte
    private static final byte[] RAW = "{ \"manifestNo\":\"m\",   \"carrierInternalNotes\":\"keep me\" }"
            .getBytes(StandardCharsets.UTF_8);

    private S3ManifestArchive archive() {
        return new S3ManifestArchive(s3, new DispatchProperties(
                new DispatchProperties.Archive("test-bucket"), null, null));
    }

    @Test
    void archiveStoresTheExactBytesAsJson() throws Exception {
        archive().archive(KEY, RAW);

        ArgumentCaptor<PutObjectRequest> req = ArgumentCaptor.forClass(PutObjectRequest.class);
        ArgumentCaptor<RequestBody> body = ArgumentCaptor.forClass(RequestBody.class);
        verify(s3).putObject(req.capture(), body.capture());
        assertThat(req.getValue().bucket()).isEqualTo("test-bucket");
        assertThat(req.getValue().key()).isEqualTo(KEY);
        assertThat(req.getValue().contentType()).isEqualTo("application/json");
        try (var in = body.getValue().contentStreamProvider().newStream()) {
            assertThat(in.readAllBytes()).isEqualTo(RAW);
        }
    }

    @Test
    void fetchReturnsTheStoredBytes() {
        when(s3.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenReturn(ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), RAW));
        assertThat(archive().fetch(KEY)).hasValueSatisfying(bytes -> assertThat(bytes).isEqualTo(RAW));
    }

    @Test
    void missingKeyIsEmpty() {
        when(s3.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenThrow(NoSuchKeyException.builder().message("nope").build());
        assertThat(archive().fetch(KEY)).isEmpty();
    }

    @Test
    void removeDeletesTheKey() {
        archive().remove(KEY);
        ArgumentCaptor<DeleteObjectRequest> req = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3).deleteObject(req.capture());
        assertThat(req.getValue().bucket()).isEqualTo("test-bucket");
        assertThat(req.getValue().key()).isEqualTo(KEY);
    }
}
