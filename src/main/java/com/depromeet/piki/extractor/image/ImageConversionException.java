package com.depromeet.piki.extractor.image;

import com.depromeet.piki.extractor.common.exception.ExtractionErrorCode;
import com.depromeet.piki.extractor.common.exception.ExtractionException;

/** 변환은 한 번에 한 장이라, 혼자 변환하다 넘긴 시간·메모리는 사진 탓이고 기다리다 넘긴 시간만 서버 탓이다. */
public final class ImageConversionException extends ExtractionException {

    private ImageConversionException(String message, ExtractionErrorCode code, boolean permanent) {
        super(message, code, permanent, null);
    }

    public static ImageConversionException tooLarge() {
        return new ImageConversionException("크기 상한 초과", ExtractionErrorCode.IMAGE_UNSUPPORTED, true);
    }

    public static ImageConversionException unreadable() {
        return new ImageConversionException("사진으로 읽을 수 없음", ExtractionErrorCode.IMAGE_UNSUPPORTED, true);
    }

    public static ImageConversionException tooSlow() {
        return new ImageConversionException("혼자 변환해도 시간 초과", ExtractionErrorCode.IMAGE_UNSUPPORTED, true);
    }

    public static ImageConversionException busy() {
        return new ImageConversionException("앞 사진을 기다리다 시간 초과", ExtractionErrorCode.IMAGE_BUSY, false);
    }

    public static ImageConversionException interrupted() {
        return new ImageConversionException("변환 중 중단", ExtractionErrorCode.IMAGE_BUSY, false);
    }
}
