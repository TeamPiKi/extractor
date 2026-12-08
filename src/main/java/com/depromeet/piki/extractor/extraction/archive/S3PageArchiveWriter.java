package com.depromeet.piki.extractor.extraction.archive;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@RequiredArgsConstructor
@Component
public class S3PageArchiveWriter implements PageArchiveWriter {

    private final S3Client s3Client;

    @Override
    public void put(String bucket, String key, byte[] bytes, String contentType) {
        s3Client.putObject(
            PutObjectRequest.builder().bucket(bucket).key(key).contentType(contentType).build(),
            RequestBody.fromBytes(bytes));
    }
}
