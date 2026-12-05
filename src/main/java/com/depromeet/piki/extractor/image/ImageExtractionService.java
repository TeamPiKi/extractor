package com.depromeet.piki.extractor.image;

import com.depromeet.piki.extractor.common.storage.ImageStorage;
import com.depromeet.piki.extractor.common.storage.StoredImage;
import com.depromeet.piki.extractor.domain.ExtractionMethod;
import com.depromeet.piki.extractor.domain.ProductSnapshot;
import com.depromeet.piki.extractor.image.domain.ProductImage;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 이미지 추출 오케스트레이터. 상태 전이(markReady·raw 회수)는 호출자(core) 소관이고,
 * 이 서비스는 download→normalize→extract→crop→upload 만 책임진다.
 *
 * <p>bucket 을 요청이 주므로 환경별 버킷을 모두 다룬다.
 */
@Slf4j
@RequiredArgsConstructor
@Component
public class ImageExtractionService {

    private final ProductImageExtractor productImageExtractor;
    private final ImageNormalizer imageNormalizer;
    private final ImageCropper imageCropper;
    private final ImageStorage imageStorage;

    /** @param model 호출자가 지정한 LLM 모델(없으면 빈 문자열). 해석·대체는 Gemini 클라이언트가 지므로 그대로 넘긴다. */
    public ProductSnapshot extract(String bucket, String key, String model) {
        StoredImage stored = imageStorage.download(bucket, key);
        // download 가 S3 content-type 메타를 못 주면(메타 유실 등) 등록 때 key 에 박은 확장자로 mimeType 을 복원한다 —
        // 멀쩡한 raw 가 메타 결함만으로 비복구 실패하는 것을 막는다(key 확장자가 우리가 박은 신뢰값, content-type 은 fallback).
        String mimeType = mimeTypeFromKeyOrStored(key, stored);
        ProductImage original = ProductImage.of(stored.bytes(), mimeType);
        ConvertedImage converted = convert(bucket, key, original);

        ImageExtraction extraction = productImageExtractor.extract(converted, model);

        Optional<ProductImage> cropped = crop(converted.image(), extraction);
        // 크롭이 불가능해도 올린다 — 호출자의 READY 불변식이 imageUrl 을 요구한다.
        ProductImage result = cropped.orElse(converted.image());
        String objectKey = "items/" + UUID.randomUUID() + "." + result.extension();
        String imageUrl = imageStorage.upload(bucket, result.bytes(), objectKey, result.mimeType());
        // croppedUrl 이라는 이름과 달리 크롭하지 않은 사진(cropped=false)도 섞여 있어 함께 남긴다
        log.info(
            "image extract bucket={} key={} croppedUrl={} cropped={}",
            bucket, key, imageUrl, cropped.isPresent());

        // 이미지 경로는 원본 URL 이 없어 finalUrl 도 없고, 추출이 Gemini 라 method 는 항상 LLM 이다.
        ProductSnapshot s = extraction.snapshot();
        return new ProductSnapshot(s.link(), s.name(), imageUrl, s.currentPrice(), s.currency())
            .withOrigin(null, ExtractionMethod.LLM);
    }

    private ConvertedImage convert(String bucket, String key, ProductImage original) {
        try {
            return imageNormalizer.normalize(original);
        } catch (ImageConversionException e) {
            log.warn(
                "image rejected bucket={} key={} code={} reason={} mimeType={} bytes={}",
                bucket, key, e.code(), e.getMessage(), original.mimeType(), original.bytes().length);
            throw e;
        }
    }

    private String mimeTypeFromKeyOrStored(String key, StoredImage stored) {
        String extension = key.substring(key.lastIndexOf('.') + 1);
        String fromKey = ProductImage.mimeTypeOfExtension(extension);
        return fromKey != null ? fromKey : stored.contentType();
    }

    private Optional<ProductImage> crop(ProductImage normalized, ImageExtraction extraction) {
        return Optional.ofNullable(extraction.boundingBox())
            .flatMap(boundingBox -> imageCropper.crop(normalized, boundingBox));
    }
}
