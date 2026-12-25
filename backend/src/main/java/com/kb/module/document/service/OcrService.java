package com.kb.module.document.service;

import com.kb.module.admin.service.AuditService;
import com.kb.module.document.entity.KbDocument;
import com.kb.module.document.mapper.KbDocumentMapper;
import com.kb.module.document.storage.FileStorageService;
import com.kb.module.ingestion.entity.ParseLog;
import com.kb.module.ingestion.mapper.ParseLogMapper;
import com.kb.module.ingestion.service.IngestionService;
import com.kb.module.rag.client.VisionClient;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class OcrService {

    private static final int OCR_THREADS = 2;
    private static final int QUEUE_DEPTH = 8;
    private static final int WINDOW = QUEUE_DEPTH + OCR_THREADS;
    private static final long SUBMIT_INTERVAL_MS = 100;

    private final FileStorageService fileStorageService;
    private final KbDocumentMapper documentMapper;
    private final IngestionService ingestionService;
    private final VisionClient visionClient;
    private final AuditService auditService;
    private final ParseLogMapper parseLogMapper;

    @Value("${ocr.max-pages:500}")
    private int maxPages;

    @Value("${ocr.dpi:200}")
    private int dpi;

    @Value("${ocr.cache-dir:D:/knowledge-assistant/data/ocr-cache}")
    private String cacheDir;

    private final ExecutorService ocrPool = new ThreadPoolExecutor(
            OCR_THREADS, OCR_THREADS, 60L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(QUEUE_DEPTH),
            new ThreadPoolExecutor.CallerRunsPolicy());

    @Async("ingestionExecutor")
    public void ocrAsync(Long documentId, int pageCount) {
        KbDocument document = documentMapper.selectById(documentId);
        if (document == null) {
            return;
        }
        long ocrStart = System.currentTimeMillis();
        Path cache = Path.of(cacheDir, String.valueOf(documentId));
        try {
            byte[] pdfBytes = fileStorageService.download(document.getObjectName());
            Path tmp = Files.createTempFile("ocr-", ".pdf");
            try {
                Files.write(tmp, pdfBytes);
                String text;
                int pages;
                List<Integer> failedPages = new ArrayList<>();
                try (PDDocument doc = Loader.loadPDF(tmp.toFile())) {
                    pages = pageCount > 0 ? pageCount : doc.getNumberOfPages();
                    PDFRenderer renderer = new PDFRenderer(doc);
                    Files.createDirectories(cache);

                    StringBuilder sb = new StringBuilder();
                    Deque<CompletableFuture<Boolean>> window = new ArrayDeque<>();
                    Deque<Integer> pageNos = new ArrayDeque<>();
                    for (int i = 1; i <= pages; i++) {
                        Path pageCache = cache.resolve("page_" + i + ".txt");
                        if (Files.exists(pageCache)) {
                            sb.append(Files.readString(pageCache).trim()).append("\n\n");
                            continue;
                        }
                        String dataUrl = renderPage(renderer, i - 1);
                        window.addLast(ocrSubmit(dataUrl, pageCache, i));
                        pageNos.addLast(i);
                        if (window.size() >= WINDOW) {
                            collectOne(window, pageNos, cache, sb, failedPages);
                        }
                        Thread.sleep(SUBMIT_INTERVAL_MS);
                    }
                    while (!window.isEmpty()) {
                        collectOne(window, pageNos, cache, sb, failedPages);
                    }
                    if (pages > 0 && failedPages.size() * 10 > pages) {
                        throw new IllegalStateException("OCR 失败页 " + failedPages.size() + "/" + pages
                                + "，超过 10%：" + preview(failedPages));
                    }
                    text = sb.toString().trim();
                }
                if (text.isBlank()) {
                    throw new IllegalStateException("OCR 未提取到任何文字");
                }
                if (documentMapper.selectById(documentId) == null) {
                    log.warn("document {} removed during OCR, discard result", documentId);
                    return;
                }
                String leaks = detectTraditionalLeak(text);
                if (!leaks.isEmpty()) {
                    log.warn("OCR traditional chars remained ({}): {}", leaks.length(), leaks);
                    auditService.log("OCR_TRADITIONAL_LEAK", String.valueOf(documentId), leaks);
                }
                long ocrMs = System.currentTimeMillis() - ocrStart;

                byte[] txtBytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                FileStorageService.FileUploadResult txt = fileStorageService.upload(
                        document.getFileName() + ".txt", txtBytes, document.getKbId());
                fileStorageService.delete(document.getObjectName());

                KbDocument fresh = documentMapper.selectById(documentId);
                if (fresh != null) {
                    fresh.setObjectName(txt.objectName());
                    fresh.setFileName(txt.fileName());
                    fresh.setFileSize(txt.size());
                    fresh.setFileType("txt");
                    documentMapper.updateById(fresh);
                }
                deleteDir(cache);

                log.info("OCR done: documentId={}, pages={}, ocrMs={}, chars={}",
                        documentId, pages, ocrMs, text.length());
                auditService.log("DOC_OCR_DONE", String.valueOf(documentId),
                        "pages=" + pages + " ocrMs=" + ocrMs);
                ingestionService.ingest(documentId, ocrMs);
                if (!failedPages.isEmpty()) {
                    KbDocument done = documentMapper.selectById(documentId);
                    if (done != null && !"FAILED".equals(done.getParseStatus())) {
                        String warn = "注意：第 " + failedPages + " 页未识别出文字，可能影响问答完整性";
                        String base = done.getParseError();
                        String merged = base == null || base.isBlank() ? warn : base + "；" + warn;
                        done.setParseError(merged.length() > 1000 ? merged.substring(0, 1000) : merged);
                        documentMapper.updateById(done);
                    }
                }
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (Exception e) {
            log.error("OCR failed, documentId={}", documentId, e);
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            String full = "OCR 失败：" + message + "（已完成页已缓存，重新解析可续跑）";
            try {
                KbDocument failed = documentMapper.selectById(documentId);
                if (failed != null) {
                    failed.setParseStatus("FAILED");
                    failed.setParseError(full.length() > 1000 ? full.substring(0, 1000) : full);
                    documentMapper.updateById(failed);
                }
                saveFailLog(document, full, System.currentTimeMillis() - ocrStart);
                auditService.log("DOC_OCR_FAILED", String.valueOf(documentId), message);
            } catch (Exception dbError) {
                log.error("更新失败状态失败，请检查DB状态", dbError);
            }
        }
    }

    private CompletableFuture<Boolean> ocrSubmit(String dataUrl, Path pageCache, int pageNo) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                String pageText = simplify(visionClient.ocrPage(dataUrl));
                if (pageText == null || pageText.isBlank()) {
                    log.warn("OCR page {} empty result", pageNo);
                    return false;
                }
                Files.writeString(pageCache, pageText);
                return true;
            } catch (Exception e) {
                log.warn("OCR page {} failed: {}", pageNo, e.getMessage());
                return false;
            }
        }, ocrPool);
    }

    private void collectOne(Deque<CompletableFuture<Boolean>> window, Deque<Integer> pageNos,
                            Path cache, StringBuilder sb, List<Integer> failedPages) {
        int pageNo = pageNos.removeFirst();
        boolean ok = false;
        try {
            ok = window.removeFirst().join();
        } catch (Exception ignored) {
        }
        if (ok) {
            try {
                String pageText = Files.readString(cache.resolve("page_" + pageNo + ".txt")).trim();
                if (!pageText.isBlank() && !pageText.equals("（无文字内容）")) {
                    sb.append(pageText).append("\n\n");
                }
                return;
            } catch (Exception ignored) {
            }
        }
        failedPages.add(pageNo);
        sb.append("（第 ").append(pageNo).append(" 页识别失败）\n\n");
    }

    private String detectTraditionalLeak(String text) {
        StringBuilder leaks = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (DETECT_CHARS.indexOf(c) >= 0 && leaks.indexOf(String.valueOf(c)) < 0) {
                leaks.append(c);
            }
        }
        return leaks.toString();
    }

    private String preview(List<Integer> failedPages) {
        return failedPages.size() <= 20 ? failedPages.toString()
                : failedPages.subList(0, 20) + " ...";
    }

    private String renderPage(PDFRenderer renderer, int pageIndex) throws Exception {
        BufferedImage image = renderer.renderImage(pageIndex, dpi / 72.0f);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(image, "png", baos);
        return "data:image/png;base64,"
                + Base64.getEncoder().encodeToString(baos.toByteArray());
    }

    // 常见繁→简映射兜底（模型未必 100% 遵守"输出简体中文"），按需在两串末尾追加，保持等长对齐
    private static final String T_CHARS =
            "東華學條證員務師門長馬鳥語讀書會體樂藝濟於從錢銀網訊記設電話動場國級個開關見規劃標準處實業產經營辦職權責運輸車轉聯歷鐘點數據單無為內廳灣劉陳楊許趙張孫蔣謝們來後麼這邊軍農歲豐廣慶歡醫藥護紀維續編選舉養報復複匯資費貸買賣質億萬課賽協範圍圖錄誌識議訓譯講譽讚說請論談誠詳詢該調諾變讓屬幾強歸當發監眾確禮種稱積穩窮節簡類純紙紅約練總織繼響項順須領頻題顏願顧飛餘館馮驅驗髮鬥鬧魚鳳麗麥齊龍償嚴園婦專幹廢徵憶掛擔擬暢構機欄獨環現異盤稅競築簽糧給絕緊縮罰聽聰與艱藍裝覺訴誇認誤誰諸謀謂謠謹賦賬贈軌較輩輪轄輿週進過適遷還鄉針鋪錯鍵鎮鏈闡陰際難靈靜韓頂預頑頭顆顯風飯餅驚騙鳴齡則測應獎係違輕並檔貴間賤裡";
    private static final String S_CHARS =
            "东华学条证员务师门长马鸟语读书会体乐艺济于从钱银网讯记设电话动场国级个开关见规划标准处实业产经营办职权责运输车转联历钟点数据单无为内厅湾刘陈杨许赵张孙蒋谢们来后么这边军农岁丰广庆欢医药护纪维续编选举养报复复汇资费贷买卖质亿万课赛协范围图录志识议训译讲誉赞说请论谈诚详询该调诺变让属几强归当发监众确礼种称积稳穷节简类纯纸红约练总织继响项顺须领频题颜愿顾飞余馆冯驱验发斗闹鱼凤丽麦齐龙偿严园妇专干废征忆挂担拟畅构机栏独环现异盘税竞筑签粮给绝紧缩罚听聪与艰蓝装觉诉夸认误谁诸谋谓谣谨赋账赠轨较辈轮辖舆周进过适迁还乡针铺错键镇链阐阴际难灵静韩顶预顽头颗显风饭饼惊骗鸣龄则测应奖系违轻并档贵间贱里";
    // 检测集（只查不转）：T_CHARS + 扩展常见繁体字，命中的都是漏网字，告警后可追加进 T_CHARS
    private static final String DETECT_EXTRA =
            "愛寶罷恥晉榮潤澤擊擺斷時曆殘毀決沒淨溫滅漢漣潑瀕災煙熱牆獲瓊畢瞭皺竅糞組結統繡義習肅臟臨舊艦虛親試詞賠賴軟載輔輛達遞遺遲邁鄭釋鋒鋼鍊鎖鏡闊陽隨險雙雲韌頗頌騰鬍魯齡龜饑饒駐騙備筆幣別賓撥佈艙層塵懲衝醜廚觸傳瘡叢湊竄帶膽彈導島燈鄧敵締墊釣疊凍對隊頓奪鵝額惡兒爾餌貳閥販訪紡紛墳奮憤瘋縫諷膚負蓋趕剛崗綱鞏溝購穀觀慣貫櫃駭號轟鴻壺滬畫懷壞緩換喚黃揮輝賄穢渾夥貨禍績極擠劑計夾價駕殲揀撿儉減薦鑑踐將漿醬膠澆驕嬌攪繳絞轎階潔誡屆盡勁莖徑劇懼凱墾懇庫褲塊寬礦虧擴臘蠟萊蘭攔爛濫撈勞壘淚離厲勵隸蓮連憐煉兩諒療遼獵鄰嶺聾嚨壟隴樓陸慮濾亂羅蘿邏絡媽罵嗎脈瞞蠻滿貓悶夢謎彌憫謬畝納撓腦惱膩釀寧擰濘紐濃歐毆龐噴鵬飄貧蘋憑撲譜臍騎豈啟氣棄謙鉗淺譴槍搶橋僑竊欽氫傾頃區趨勸卻擾絨銳閏灑薩傘喪掃澀殺紗篩曬刪閃陝繕傷賞燒紹攝紳審腎滲聲繩勝聖濕詩駛勢飾視壽獸樞術樹帥碩爍絲飼聳訟誦甦雖損瑣態攤癱貪罈嘆湯燙濤討鐵銅塗團頹蛻脫鴕橢窪襪彎韋偉偽緯衛聞紋問甕撾渦窩臥嗚烏誣蕪嫵霧錫犧戲細蝦峽狹廈鮮纖鹹賢銜線憲縣餡鑲蕭銷曉嘯蠍挾攜寫瀉釁興兇洶鏽噓鬚緒軒懸癬尋馴遜壓鴉鴨啞亞訝閹閻厭艷鴦揚瘍癢樣搖爺頁葉頤儀蟻詣繹蔭飲隱櫻嬰鷹纓瑩螢蠅贏穎喲擁傭踴憂優郵猶誘漁娛嶼鬱籲禦獄馭淵圓緣遠躍鑰嶽粵悅閱蘊韻雜贓髒鑿棗擇賊紮軋閘詐齋氈戰棧漲帳脹貞偵診陣掙睜猙爭幀執擲滯終軸晝驟豬燭矚囑貯鑄賺莊妝壯狀錐墜諄濁茲漬蹤縱鄒詛鑽";
    private static final String DETECT_CHARS = T_CHARS + DETECT_EXTRA;

    private String simplify(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            int idx = T_CHARS.indexOf(c);
            sb.append(idx >= 0 ? S_CHARS.charAt(idx) : c);
        }
        return sb.toString();
    }

    private void deleteDir(Path dir) {
        try (var stream = Files.walk(dir)) {
            stream.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (Exception e) {
                    log.warn("delete ocr cache entry failed: {}", p, e);
                }
            });
        } catch (Exception e) {
            log.warn("delete ocr cache dir failed: {}", dir, e);
        }
    }

    private void saveFailLog(KbDocument document, String message, long ocrMs) {
        try {
            ParseLog parseLog = new ParseLog();
            parseLog.setDocumentId(document.getId());
            parseLog.setKbId(document.getKbId());
            parseLog.setStatus("FAILED");
            parseLog.setParseMs(ocrMs);
            parseLog.setTotalMs(ocrMs);
            parseLog.setErrorMessage(message != null && message.length() > 1000
                    ? message.substring(0, 1000) : message);
            parseLog.setCreateTime(LocalDateTime.now());
            parseLogMapper.insert(parseLog);
        } catch (Exception e) {
            log.warn("save ocr fail log failed, documentId={}", document.getId(), e);
        }
    }

    @PreDestroy
    public void shutdown() {
        ocrPool.shutdownNow();
    }
}
