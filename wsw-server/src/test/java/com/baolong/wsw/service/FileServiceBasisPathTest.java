package com.baolong.wsw.service;

import com.baolong.wsw.common.BizException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 白盒测试：基本路径测试法（Basis Path Testing）——李浩铭模块「文件上传」核心逻辑。
 *
 * <p>被测方法：{@link FileService#store(MultipartFile)}，对应分工书 4.3 的
 * {@code POST /files/upload} 与验收标准 ⑤「超大上传返回明确文案而非 500」。
 *
 * <h3>一、控制流图</h3>
 * <pre>
 *   ① file == null || file.isEmpty() ? ──T──▶ 40002「请选择要上传的文件」
 *        │F
 *   ② file.getSize() &gt; 5MB ? ────────T──▶ 40002「文件不能超过 5MB」
 *        │F
 *   ③ originalFilename == null ? "" : 原名   ← 条件表达式
 *        │
 *   ④ dot &gt;= 0 &amp;&amp; dot &lt; len-1 ? ──F──▶ ext = ""
 *        │T                                  │
 *        └─▶ ext = 后缀小写 ────────────────┤
 *                                          ▼
 *   ⑤ !ALLOWED.contains(ext) ? ──T──▶ 40002「只支持 jpg/png/gif/webp/pdf」
 *        │F
 *   ⑥ 落盘 try ──IOException──▶ 40002「文件保存失败：…」
 *        │正常
 *        ▼ 返回 /files/upload/yyyyMM/&lt;uuid&gt;.&lt;ext&gt;
 * </pre>
 *
 * <p>判定节点：①②③④⑤ 共 5 个；若把 {@code try/catch} 的异常边作为第 ⑥ 个判定计入
 * （本仓库既有约定按 if/三元/catch 各算 1 个节点），<b>V(G) = 6 + 1 = 7</b>；
 * 不计异常边则为 6。本报告取更严格的 7，用 E − N + 2 验算一致。
 *
 * <h3>二、基本路径集（7 条，全部可行）</h3>
 * <pre>
 *   FP-01  ①T                       FS-01(null) + FS-02(空文件)  ← 两个短路子条件
 *   FP-02  ①F ②T                   FS-03  5MB+1
 *   FP-03  ①F②F ③T ④F ⑤T         FS-04  原文件名为 null
 *   FP-04  ①F②F ③F ④F ⑤T         FS-05(无点) + FS-06(点末位)  ← ④ 两个短路子条件
 *   FP-05  ①F②F ③F ④T ⑤T         FS-07  x.exe
 *   FP-06  ①F②F ③F ④T ⑤F ⑥正常  FS-08  photo.PNG → 成功（顺带验证大小写归一）
 *   FP-07  ①F②F ③F ④T ⑤F ⑥异常  FS-09  transferTo 抛 IOException
 * </pre>
 *
 * <p>共 9 个测试方法：7 条基本路径 + 2 条条件覆盖补充（FS-02、FS-06）。
 * 断言里校验<b>错误码、提示文案、落盘目录、后缀大小写</b>，因为多条路径的异常码相同，
 * 只有靠输入与文案才能证明走的是哪一条分支。
 *
 * <p><b>注意（文档与代码的差异）</b>：分工书 4.3 写「超 <b>8MB</b> 上传返回明确文案」，
 * 实际 {@code FileService.MAX_SIZE} 是 <b>5MB</b>；8MB 那句是
 * {@code GlobalExceptionHandler} 对 {@code MaxUploadSizeExceededException} 的兜底文案
 * （Spring multipart 上限，发生在进 Controller 之前）。两层限制都要在报告里说明，
 * 否则答辩对不上。
 *
 * <p>测试用 JUnit {@code @TempDir} 临时改写 {@code user.dir}，避免把 uploads 写进项目目录。
 */
@DisplayName("白盒-基本路径：FileService 文件上传")
class FileServiceBasisPathTest {

    private final FileService fileService = new FileService();

    @TempDir Path tempDir;
    private String originalUserDir;

    @BeforeEach
    void redirectUploadRoot() {
        originalUserDir = System.getProperty("user.dir");
        System.setProperty("user.dir", tempDir.toString());
    }

    @AfterEach
    void restoreUserDir() {
        System.setProperty("user.dir", originalUserDir);
    }

    private BizException expectBadRequest(MultipartFile file, String keyword) {
        BizException ex = assertThrows(BizException.class, () -> fileService.store(file));
        assertEquals(40002, ex.getCode(), "必须是明确的业务错误，而不是落到 500");
        assertTrue(ex.getMessage().contains(keyword), "实际提示：" + ex.getMessage());
        return ex;
    }

    private MockMultipartFile upload(String originalFilename, byte[] content) {
        return new MockMultipartFile("file", originalFilename, "image/png", content);
    }

    // ======================================================== V(G) = 7 的基本路径

    @Test
    @DisplayName("FP-01/FS-01 ①T（file==null）：空对象 → 请选择要上传的文件")
    void fp01NullFile() {
        expectBadRequest(null, "请选择要上传的文件");
    }

    @Test
    @DisplayName("FP-01/FS-02 ①T（isEmpty）：空内容 → 同一分支的右短路子条件")
    void fp01bEmptyFile() {
        expectBadRequest(upload("a.png", new byte[0]), "请选择要上传的文件");
    }

    @Test
    @DisplayName("FP-02 ①F②T：超过 5MB → 明确文案，不是 500")
    void fp02Oversize() {
        byte[] tooBig = new byte[5 * 1024 * 1024 + 1];
        expectBadRequest(upload("big.png", tooBig), "文件不能超过 5MB");
    }

    @Test
    @DisplayName("FP-03 ①F②F③T④F⑤T：原文件名为 null → 后缀为空被拒")
    void fp03NullOriginalFilename() {
        MultipartFile file = mock(MultipartFile.class);
        when(file.isEmpty()).thenReturn(false);
        when(file.getSize()).thenReturn(8L);
        when(file.getOriginalFilename()).thenReturn(null);

        expectBadRequest(file, "只支持");
    }

    @Test
    @DisplayName("FP-04/FS-05 ①F②F③F④F(dot<0)⑤T：文件名没有点 → 后缀为空被拒")
    void fp04NoDot() {
        expectBadRequest(upload("README", "x".getBytes()), "只支持");
    }

    @Test
    @DisplayName("FP-04/FS-06 ①F②F③F④F(dot==len-1)⑤T：点在末位 → ④ 的右短路子条件")
    void fp04bTrailingDot() {
        expectBadRequest(upload("a.", "x".getBytes()), "只支持");
    }

    @Test
    @DisplayName("FP-05 ①F②F③F④T⑤T：后缀不在白名单 → 被拒")
    void fp05DisallowedExtension() {
        expectBadRequest(upload("x.exe", "x".getBytes()), "只支持");
    }

    @Test
    @DisplayName("FP-06 ①F②F③F④T⑤F⑥正常：大写 .PNG 归一为小写并落盘")
    void fp06SuccessAndExtensionNormalized() throws IOException {
        String url = fileService.store(upload("photo.PNG", "PNG".getBytes()));

        String month = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMM"));
        assertTrue(url.startsWith("/files/upload/" + month + "/"), "实际：" + url);
        assertTrue(url.endsWith(".png"), "后缀必须由 PNG 归一为 png，实际：" + url);
        Path dir = tempDir.resolve("uploads").resolve(month);
        assertTrue(Files.isDirectory(dir));
        try (Stream<Path> files = Files.list(dir)) {
            assertEquals(1L, files.count(), "成功路径必须真的写出一个文件");
        }
    }

    @Test
    @DisplayName("FP-07 ①F②F③F④T⑤F⑥异常：落盘 IOException → 文件保存失败，不是 500")
    void fp07IoExceptionWrappedAsBizException() throws IOException {
        MultipartFile file = mock(MultipartFile.class);
        when(file.isEmpty()).thenReturn(false);
        when(file.getSize()).thenReturn(8L);
        when(file.getOriginalFilename()).thenReturn("a.png");
        doThrow(new IOException("disk full")).when(file).transferTo(any(File.class));

        expectBadRequest(file, "文件保存失败");
    }
}
