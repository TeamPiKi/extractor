package com.depromeet.piki.extractor.image;

import com.depromeet.piki.extractor.image.domain.ProductImage;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/** {@link ImageNormalizer} 만 만들 수 있다. LLM 경계가 이 타입만 받아, 변환하지 않은 사진이 LLM 에 가는 경로가 없다. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class ConvertedImage {

    private final ProductImage image;

    public ProductImage image() {
        return image;
    }
}
