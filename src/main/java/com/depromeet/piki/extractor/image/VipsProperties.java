package com.depromeet.piki.extractor.image;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param sandboxCommand libvips 명령 앞에 붙는 래퍼. 사용자 파일을 네이티브 디코더에 넘기는 데 대한 완화다. {@code choom} 은
 *     메모리가 모자랄 때 커널이 JVM 대신 변환 프로세스를 죽이게 하고, {@code setpriv} 는 디코더가 뚫려도 서비스 권한을 못
 *     쓰게 권한 없는 사용자로 내린다.
 * @param budget 사진 한 장의 변환에 쓰는 시간의 상한. 앞 사진을 기다리는 시간까지 포함한다. 뒤이은 LLM 호출과 합쳐 호출자의
 *     read 타임아웃 안에 들어야 한다.
 */
@ConfigurationProperties("vips")
public record VipsProperties(
    @DefaultValue({
        "choom", "-n", "1000", "--",
        "setpriv", "--reuid=nobody", "--regid=nogroup", "--clear-groups", "--no-new-privs"
    }) List<String> sandboxCommand,
    @DefaultValue("25s") Duration budget
) {}
