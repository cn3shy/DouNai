package io.github.cn3shy.dounai.web;

import java.nio.file.Files;
import java.nio.file.Path;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/**
 * 前端构建产物（dounai/dist）的定位：工作目录下有 dounai/dist 就用它（前端单独更新不用重打包），
 * 否则回落到打进 jar 的 classpath 副本。Maven 构建时会把 ../dounai/dist 一并打进 jar。
 */
@Component
public class FrontendAssets {
    public static final String CLASSPATH_DIR = "dounai/dist/";
    private static final String FS_DIR = "dounai/dist";

    /** 工作目录覆盖目录的 file: URL；不存在时 Spring 会自动跳到下一个 location。 */
    public String filesystemLocation() {
        return Path.of(FS_DIR).toAbsolutePath().normalize().toUri().toString();
    }

    public String classpathLocation() {
        return "classpath:" + CLASSPATH_DIR;
    }

    /** 按相对路径取文件；两处都没有返回 null。路径不允许逃出 dist 目录。 */
    public Resource resolve(String relativePath) {
        if (relativePath == null || relativePath.isEmpty() || relativePath.startsWith("/") || relativePath.contains("..")) {
            return null;
        }
        Path fs = Path.of(FS_DIR, relativePath).normalize();
        if (fs.startsWith(FS_DIR) && Files.isRegularFile(fs)) return new FileSystemResource(fs);
        ClassPathResource cp = new ClassPathResource(CLASSPATH_DIR + relativePath);
        return cp.exists() ? cp : null;
    }

    /** 前端产物是否可用（任一来源有 index.html）。 */
    public boolean available() {
        return resolve("index.html") != null;
    }
}
