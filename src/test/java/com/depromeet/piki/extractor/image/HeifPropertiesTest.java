package com.depromeet.piki.extractor.image;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

class HeifPropertiesTest {

    /** 프로세스 인자는 낱말마다 한 원소여야 한다. 한 원소로 뭉치면 그 문자열 전체를 실행 파일 이름으로 찾는다. */
    @Test
    @DisplayName("설정을 주지 않으면 변환 명령이 낱말별로 나뉜다")
    void bindsDefaultCommandAsSeparateArguments() {
        HeifProperties bound = boundDefaults();

        assertEquals(
            List.of(
                "choom", "-n", "1000", "--",
                "setpriv", "--reuid=nobody", "--regid=nogroup", "--clear-groups", "--no-new-privs",
                "heif-dec"),
            bound.decoderCommand());
    }

    /** 앱이 기동할 때와 같은 바인딩으로 기본값을 만든다. */
    static HeifProperties boundDefaults() {
        return Binder.get(new MockEnvironment()).bindOrCreate("heif", HeifProperties.class);
    }
}
