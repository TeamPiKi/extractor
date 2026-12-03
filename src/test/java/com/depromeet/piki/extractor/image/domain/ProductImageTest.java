package com.depromeet.piki.extractor.image.domain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ProductImageTest {

    @ParameterizedTest
    @ValueSource(strings = {"image/png", "image/jpeg", "image/webp", "image/heic", "image/heif"})
    @DisplayName("지원하는 MIME 타입이면 ProductImage 가 생성된다")
    void createsForSupportedMimeType(String mimeType) {
        byte[] bytes = {1, 2, 3};

        ProductImage image = ProductImage.of(bytes, mimeType);

        assertEquals(mimeType, image.mimeType());
        assertArrayEquals(bytes, image.bytes());
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMAGE/JPEG", "Image/Png", "image/jpeg; charset=utf-8", "  image/webp  "})
    @DisplayName("대소문자·파라미터가 섞인 MIME 타입도 정규화되어 생성된다")
    void normalizesMixedCaseAndParameterMimeType(String mimeType) {
        ProductImage image = ProductImage.of(new byte[] {1, 2, 3}, mimeType);

        int semicolon = mimeType.indexOf(';');
        String beforeSemicolon = semicolon >= 0 ? mimeType.substring(0, semicolon) : mimeType;
        String expected = beforeSemicolon.trim().toLowerCase(Locale.ROOT);
        assertEquals(expected, image.mimeType());
    }

    @Test
    @DisplayName("생성에 쓰인 원본 배열을 변경해도 ProductImage 내부는 영향받지 않는다")
    void defensiveCopyOfSourceArray() {
        byte[] original = {1, 2, 3};
        ProductImage image = ProductImage.of(original, "image/png");

        original[0] = 99;

        assertArrayEquals(new byte[] {1, 2, 3}, image.bytes());
    }

    @Test
    @DisplayName("bytes 로 반환된 배열을 변경해도 ProductImage 내부는 영향받지 않는다")
    void defensiveCopyOfReturnedArray() {
        ProductImage image = ProductImage.of(new byte[] {1, 2, 3}, "image/png");

        image.bytes()[0] = 99;

        assertArrayEquals(new byte[] {1, 2, 3}, image.bytes());
    }

    @Test
    @DisplayName("빈 바이트 배열이면 예외가 발생한다")
    void emptyBytesThrows() {
        assertThrows(ProductImageException.class, () -> ProductImage.of(new byte[0], "image/png"));
    }

    @Test
    @DisplayName("MIME 타입이 null 이면 예외가 발생한다")
    void nullMimeTypeThrows() {
        assertThrows(ProductImageException.class, () -> ProductImage.of(new byte[] {1}, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"image/gif", "image/bmp", "image/svg+xml", "application/pdf", "text/plain", ""})
    @DisplayName("지원하지 않는 MIME 타입이면 예외가 발생한다")
    void unsupportedMimeTypeThrows(String mimeType) {
        assertThrows(ProductImageException.class, () -> ProductImage.of(new byte[] {1}, mimeType));
    }

    @ParameterizedTest
    @CsvSource({
        "image/png, png",
        "image/jpeg, jpg",
        "image/webp, webp",
        "image/heic, heic",
        "image/heif, heif",
    })
    @DisplayName("MIME 타입에서 스토리지 object key 확장자를 도출한다")
    void derivesStorageExtensionFromMimeType(String mimeType, String expected) {
        assertEquals(expected, ProductImage.of(new byte[] {1}, mimeType).extension());
    }

    @Test
    @DisplayName("of 는 바이트가 null 이어도 계약 예외다 — NPE 로 새면 확정 실패가 일시 실패로 오분류된다")
    void nullBytesIsContractFailure() {
        assertThrows(ProductImageException.class, () -> ProductImage.of(null, "image/png"));
    }
}
