package io.github.cn3shy.dounai;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

import io.github.cn3shy.dounai.auth.ShyIdProperties;
import io.github.cn3shy.dounai.config.DounaiProperties;

@SpringBootApplication
@EnableConfigurationProperties({DounaiProperties.class, ShyIdProperties.class})
@EnableScheduling
@MapperScan("io.github.cn3shy.dounai.mapper")
public class DounaiApplication {
    public static void main(String[] args) {
        SpringApplication.run(DounaiApplication.class, args);
    }
}
