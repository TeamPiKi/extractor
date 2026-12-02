package com.depromeet.piki.extractor.image;

import com.depromeet.piki.extractor.image.domain.BoundingBox;
import java.awt.image.BufferedImage;
import java.awt.image.WritableRaster;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/**
 * JPEG 의 EXIF 회전 정보. 휴대폰은 세로 사진도 가로 픽셀로 저장하고 "보여줄 때 돌리라" 는 값만 남긴다.
 *
 * <p>HEIC 에는 쓰지 않는다. {@link HeifDecoder} 의 변환 명령이 회전까지 적용해 돌려준다.
 *
 * <p>메타데이터 라이브러리를 쓰지 않고 값 하나만 직접 읽는다. metadata-extractor 는 파일이 주장하는 길이만큼 메모리를
 * 잡아, 조작된 사진 한 장으로 서비스가 죽는 것을 확인했다. 여기서는 받은 바이트 밖을 읽지도, 새로 잡지도 않는다.
 *
 * @param swapAxes 보이는 세로축이 저장된 가로축인가
 * @param flipX 저장된 가로 방향이 뒤집혀 있는가
 * @param flipY 저장된 세로 방향이 뒤집혀 있는가
 */
record ExifOrientation(boolean swapAxes, boolean flipX, boolean flipY) {

    private static final ExifOrientation UPRIGHT = new ExifOrientation(false, false, false);

    /** EXIF 표준의 Orientation 값 1-8 순서다. */
    private static final List<ExifOrientation> BY_TAG_VALUE = List.of(
        UPRIGHT,
        new ExifOrientation(false, true, false),
        new ExifOrientation(false, true, true),
        new ExifOrientation(false, false, true),
        new ExifOrientation(true, false, false),
        new ExifOrientation(true, false, true),
        new ExifOrientation(true, true, true),
        new ExifOrientation(true, true, false));

    private static final int ABSENT = 0;
    private static final int JPEG_START = 0xFFD8;
    private static final int MARKER_START_OF_SCAN = 0xDA;
    private static final int MARKER_APP1 = 0xE1;
    private static final int EXIF_SIGNATURE = 0x45786966;
    private static final int EXIF_HEADER_LENGTH = 10;
    private static final short LITTLE_ENDIAN_MARK = 0x4949;
    private static final int IFD_ENTRY_LENGTH = 12;
    private static final int TAG_ORIENTATION = 0x0112;

    /** JPEG 가 아니거나 회전 정보가 없거나 깨졌으면 저장된 방향을 그대로 보이는 방향으로 본다. */
    static ExifOrientation ofJpeg(byte[] bytes) {
        try {
            return ofTagValue(readTagValue(ByteBuffer.wrap(bytes)));
        } catch (IndexOutOfBoundsException e) {
            return UPRIGHT;
        }
    }

    static ExifOrientation ofTagValue(int value) {
        return value >= 1 && value <= BY_TAG_VALUE.size() ? BY_TAG_VALUE.get(value - 1) : UPRIGHT;
    }

    private static int readTagValue(ByteBuffer jpeg) {
        if (Short.toUnsignedInt(jpeg.getShort(0)) != JPEG_START) {
            return ABSENT;
        }
        int segment = 2;
        while (Byte.toUnsignedInt(jpeg.get(segment)) == 0xFF) {
            int marker = Byte.toUnsignedInt(jpeg.get(segment + 1));
            if (marker == MARKER_START_OF_SCAN) {
                return ABSENT;
            }
            if (marker == MARKER_APP1 && jpeg.getInt(segment + 4) == EXIF_SIGNATURE) {
                int tiffStart = segment + EXIF_HEADER_LENGTH;
                return orientationIn(jpeg.slice(tiffStart, jpeg.capacity() - tiffStart));
            }
            segment += 2 + Short.toUnsignedInt(jpeg.getShort(segment + 2));
        }
        return ABSENT;
    }

    private static int orientationIn(ByteBuffer tiff) {
        tiff.order(tiff.getShort(0) == LITTLE_ENDIAN_MARK ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
        int directory = tiff.getInt(4);
        int entries = Short.toUnsignedInt(tiff.getShort(directory));
        for (int i = 0; i < entries; i++) {
            int entry = directory + 2 + i * IFD_ENTRY_LENGTH;
            if (Short.toUnsignedInt(tiff.getShort(entry)) == TAG_ORIENTATION) {
                return Short.toUnsignedInt(tiff.getShort(entry + 8));
            }
        }
        return ABSENT;
    }

    BoundingBox toStored(BoundingBox upright) {
        int xMin = swapAxes ? upright.yMin() : upright.xMin();
        int xMax = swapAxes ? upright.yMax() : upright.xMax();
        int yMin = swapAxes ? upright.xMin() : upright.yMin();
        int yMax = swapAxes ? upright.xMax() : upright.yMax();
        int max = BoundingBox.NORMALIZED_MAX;
        return new BoundingBox(
            flipY ? max - yMax : yMin,
            flipX ? max - xMax : xMin,
            flipY ? max - yMin : yMax,
            flipX ? max - xMin : xMax);
    }

    BufferedImage toUpright(BufferedImage stored) {
        if (equals(UPRIGHT)) {
            return stored;
        }
        int width = swapAxes ? stored.getHeight() : stored.getWidth();
        int height = swapAxes ? stored.getWidth() : stored.getHeight();
        // getRGB·setRGB 로 옮기면 흑백 사진의 밝기가 바뀌고 픽셀당 메모리도 는다. 원본과 같은 형식으로 값만 옮긴다
        WritableRaster source = stored.getRaster();
        WritableRaster target = stored.getColorModel().createCompatibleWritableRaster(width, height);
        Object pixel = null;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int storedX = swapAxes ? y : x;
                int storedY = swapAxes ? x : y;
                pixel = source.getDataElements(
                    flipX ? stored.getWidth() - 1 - storedX : storedX,
                    flipY ? stored.getHeight() - 1 - storedY : storedY,
                    pixel);
                target.setDataElements(x, y, pixel);
            }
        }
        return new BufferedImage(stored.getColorModel(), target, stored.isAlphaPremultiplied(), null);
    }
}
