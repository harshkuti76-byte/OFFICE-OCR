package com.officeocr.html;

import com.officeocr.client.OcrServiceClient;
import com.officeocr.config.AppProperties;
import com.officeocr.dto.InternalOcrDtos.CreditReportFactsDto;
import com.officeocr.dto.InternalOcrDtos.InternalDocumentResultDto;
import com.officeocr.dto.InternalOcrDtos.PageClassificationDto;
import com.officeocr.dto.InternalOcrDtos.SemanticCandidateDto;
import com.officeocr.extraction.FieldNormalizationService;
import com.officeocr.personal.PersonalInfoExtractionService;
import com.officeocr.personal.PersonalInfoExtractionService.ExtractedPersonalInfo;
import com.officeocr.personal.PersonalInfoExtractionService.PersonalInfoItem;
import com.officeocr.summary.IndianCurrencyFormatter;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.jsoup.select.Elements;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Pure Java Jsoup HTML/HTM document parser, table extractor (with rowspan/colspan expansion),
 * report classifier, metadata & account-level extractor, embedded-image validator, and security guard.
 * Never executes scripts, never fetches external resources, and never uses PDFBox or external AI APIs.
 */
@Service
public class HtmlDocumentExtractor {

    public static final String METHOD_DIRECT = "HTML_DIRECT_PARSE";
    public static final String METHOD_EMBEDDED_OCR = "HTML_EMBEDDED_IMAGE_OCR";

    private static final int MAX_TABLES = 250;
    private static final int MAX_ROWS_PER_TABLE = 2000;
    private static final int MAX_COLS_PER_TABLE = 60;
    private static final int MAX_NESTING_DEPTH = 200;
    private static final int MAX_EMBEDDED_IMAGE_BYTES = 5 * 1024 * 1024;
    private static final DateTimeFormatter OUT_DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private static final Pattern META_CHARSET_RE = Pattern.compile(
            "(?i)<meta[^>]+charset\\s*=\\s*[\"']?([a-zA-Z0-9._\\-]+)[\"']?"
    );
    private static final Pattern DATA_URI_IMG_RE = Pattern.compile(
            "(?i)^data:image/(png|jpeg|jpg|bmp|tiff);base64,(.+)$", Pattern.DOTALL
    );
    private static final Pattern EXTERNAL_URL_RE = Pattern.compile(
            "(?i)^(?:https?://|file://|ftp://|//)"
    );
    private static final Pattern CMR_RE = Pattern.compile("(?i)\\bCMR[-\\s]?((?:10|[1-9]))\\b");
    private static final Pattern SCORE_3DIGIT_RE = Pattern.compile("(?<![\\d/-])([3-8]\\d{2}|900)(?![\\d/-])");
    private static final Pattern SPECIAL_SCORE_RE = Pattern.compile("(?i)\\b(NH|N/?A|NO[-\\s]?HIT|NOT\\s+AVAILABLE|-1)\\b");
    private static final Pattern PAN_RE = Pattern.compile("\\b([A-Z]{5}[0-9]{4}[A-Z])\\b");
    private static final Pattern GSTIN_RE = Pattern.compile("\\b(\\d{2}[A-Z]{5}\\d{4}[A-Z][1-9A-Z]Z[0-9A-Z])\\b");
    private static final Pattern DATE_RE = Pattern.compile(
            "(?i)\\b(\\d{1,2}[-/.]\\d{1,2}[-/.]\\d{4}|\\d{4}-\\d{2}-\\d{2}|\\d{1,2}[-/\\s]+(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*[-/\\s]+\\d{4})\\b"
    );
    private static final Pattern HIST_POS_RE = Pattern.compile(
            "(?i)\\b(?:overdue\\s+(?:has\\s+been\\s+)?reported\\s+in\\s+(?:the\\s+)?past|"
                    + "(?:past|historical)\\s+overdue\\s*[:\\-]\\s*(?:yes|[1-9]\\d*|rs\\.?\\s*[1-9])|"
                    + "(?:asset\\s+classification|account\\s+status|reported\\s+as)\\s*[:\\-]\\s*(?:sma[-\\s]?[12]|sub[-\\s]?standard|doubtful|loss\\s+asset))\\b"
    );
    private static final Pattern LEGEND_CUTOFF_RE = Pattern.compile(
            "(?is)(?:\\bend\\s+of\\s+(?:consumer\\s+base|commercial\\s+ace|credit\\s+information|report)\\b|"
                    + "\\bsection\\s*,?\\s*code\\s+description\\b|\\bexplanation\\s+of\\s+codes\\b|\\bglossary\\s+of\\s+terms\\b)"
    );
    private static final Pattern HIST_ABSENT_RE = Pattern.compile(
            "(?i)(?:\\bno\\s+overdue\\s+reported\\s+at\\s+present\\s+and\\s+in\\s+the\\s+past\\b|"
                    + "\\bno\\s+(?:past|historical)\\s+overdue\\b|"
                    + "\\bnil\\s+overdue\\s+history\\b|"
                    + "\\b(?:past|historical)\\s+overdue\\s*[:\\-]\\s*(?:no|nil|none|0|0\\.00)\\b)"
    );
    private static final Pattern CLEAN_DPD_RE = Pattern.compile("(?m)(?:\\b(?:000|STD)\\b(?:\\s+|\\s*[|/]\\s*)){3,}\\b(?:000|STD)\\b");
    private static final Pattern NONZERO_DPD_RE = Pattern.compile("(?m)(?:\\b(?:00[1-9]|0[1-9]\\d|[1-9]\\d{2}|SMA[-\\s]?[0-2]|SUB|DBT|LSS)\\b)");
    private static final Pattern HEADER_NOISE_RE = Pattern.compile(
            "(?i)(?:days\\s+past\\s+due|upto\\s+\\d+\\s+months|\\(ac\\)|\\(dpd\\)|\\(opo\\)|payment\\s+history\\s+grid)"
    );
    private static final Pattern MAX_DPD_RE = Pattern.compile(
            "(?i)\\b(?:max(?:imum)?\\s*dpd|highest\\s*dpd|dpd)\\s*[:\\-]\\s*(\\d{1,3})\\b(?!\\s*months?\\b)"
    );

    public record HtmlTableCell(String text, int rowIndex, int colIndex, String domPath) {}

    public record HtmlTable(
            int tableIndex,
            String sectionHeading,
            String domPath,
            List<List<HtmlTableCell>> rows
    ) {}

    public record HtmlKvPair(
            String key,
            String value,
            String sectionHeading,
            String domPath,
            Integer tableIndex,
            Integer rowIndex,
            Integer colIndex,
            String rawText
    ) {}

    public record EmbeddedImage(String mimeType, String extension, byte[] bytes, String domPath, String altText) {}

    public record HtmlSecuritySummary(
            boolean hasScripts,
            boolean hasIframes,
            boolean hasExternalRefs,
            boolean hasEventHandlers,
            boolean hasForms,
            List<String> warnings
    ) {
        public boolean hasRiskyActiveContent() {
            return hasScripts || hasIframes || hasExternalRefs;
        }
    }

    public record HtmlAccountRecord(
            String accountKey,
            String status,
            BigDecimal outstanding,
            BigDecimal overdue,
            Integer tableIndex,
            Integer rowIndex,
            String sectionHeading,
            String domPath,
            String rawText
    ) {}

    public record HtmlExtractionOutcome(
            InternalDocumentResultDto resultDto,
            String extractionMethod,
            String validationStatus,
            String sanitizedPreview,
            List<String> warnings
    ) {}

    private final long maxFileBytes;
    private final FieldNormalizationService normalizationService;
    private final IndianCurrencyFormatter currencyFormatter;
    private final PersonalInfoExtractionService personalInfoService;
    private final Map<String, HtmlExtractionOutcome> parseCache = new ConcurrentHashMap<>();

    @Autowired
    public HtmlDocumentExtractor(
            AppProperties properties,
            FieldNormalizationService normalizationService,
            IndianCurrencyFormatter currencyFormatter
    ) {
        this.maxFileBytes = Math.max(1L, properties.maxFileSizeMb()) * 1024L * 1024L;
        this.normalizationService = normalizationService;
        this.currencyFormatter = currencyFormatter;
        this.personalInfoService = new PersonalInfoExtractionService(normalizationService);
    }

    public HtmlDocumentExtractor(
            long maxFileBytes,
            FieldNormalizationService normalizationService,
            IndianCurrencyFormatter currencyFormatter
    ) {
        this.maxFileBytes = maxFileBytes;
        this.normalizationService = normalizationService;
        this.currencyFormatter = currencyFormatter;
        this.personalInfoService = new PersonalInfoExtractionService(normalizationService);
    }

    public void clearCache() {
        parseCache.clear();
    }

    public Document parseHtmlDocument(byte[] rawBytes, String filename) {
        if (rawBytes == null || rawBytes.length == 0) {
            throw new IllegalArgumentException("HTML file '" + filename + "' is empty");
        }
        if (rawBytes.length > maxFileBytes) {
            throw new IllegalArgumentException("HTML file '" + filename + "' exceeds maximum allowed size");
        }
        String decoded = decodeHtmlBytes(rawBytes);
        Document doc = Jsoup.parse(decoded, "", Parser.htmlParser());
        doc.outputSettings().prettyPrint(false);
        return doc;
    }

    public String decodeHtmlBytes(byte[] rawBytes) {
        if (rawBytes.length >= 3 && (rawBytes[0] & 0xFF) == 0xEF && (rawBytes[1] & 0xFF) == 0xBB && (rawBytes[2] & 0xFF) == 0xBF) {
            return new String(rawBytes, 3, rawBytes.length - 3, StandardCharsets.UTF_8);
        }
        if (rawBytes.length >= 2 && (rawBytes[0] & 0xFF) == 0xFE && (rawBytes[1] & 0xFF) == 0xFF) {
            return new String(rawBytes, 2, rawBytes.length - 2, StandardCharsets.UTF_16BE);
        }
        if (rawBytes.length >= 2 && (rawBytes[0] & 0xFF) == 0xFF && (rawBytes[1] & 0xFF) == 0xFE) {
            return new String(rawBytes, 2, rawBytes.length - 2, StandardCharsets.UTF_16LE);
        }
        int headLen = Math.min(rawBytes.length, 4096);
        String asciiHead = new String(rawBytes, 0, headLen, StandardCharsets.ISO_8859_1);
        Matcher m = META_CHARSET_RE.matcher(asciiHead);
        if (m.find()) {
            String csName = m.group(1).trim();
            try {
                Charset declared = Charset.forName(csName);
                return new String(rawBytes, declared);
            } catch (Exception ignored) {
                // Fall back to strict UTF-8 / Windows-1252 detection
            }
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(rawBytes))
                    .toString();
        } catch (CharacterCodingException ex) {
            return new String(rawBytes, Charset.forName("windows-1252"));
        }
    }

    public HtmlSecuritySummary inspectAndSanitizeSecurity(Document doc) {
        boolean hasScripts = !doc.select("script").isEmpty();
        boolean hasIframes = !doc.select("iframe, object, embed, applet").isEmpty();
        boolean hasForms = !doc.select("form").isEmpty();
        boolean hasEventHandlers = false;
        boolean hasExternalRefs = false;
        List<String> warnings = new ArrayList<>();

        for (Element el : doc.getAllElements()) {
            for (Attribute attr : el.attributes()) {
                String k = attr.getKey().toLowerCase(Locale.ROOT);
                String v = attr.getValue() == null ? "" : attr.getValue().trim();
                if (k.startsWith("on") && k.length() > 2) {
                    hasEventHandlers = true;
                }
                if ((k.equals("src") || k.equals("href") || k.equals("action") || k.equals("data"))
                        && (EXTERNAL_URL_RE.matcher(v).find() || v.toLowerCase(Locale.ROOT).startsWith("javascript:"))) {
                    if (v.toLowerCase(Locale.ROOT).startsWith("javascript:")) {
                        hasScripts = true;
                    } else {
                        hasExternalRefs = true;
                    }
                }
            }
        }

        if (hasScripts) warnings.add("Untrusted <script> or javascript: content detected and ignored.");
        if (hasIframes) warnings.add("Embedded <iframe>/<object>/<embed> element detected and ignored.");
        if (hasEventHandlers) warnings.add("Inline DOM event handlers (on*) detected and ignored.");
        if (hasExternalRefs) warnings.add("External resource references (http/https/file/ftp) detected and NOT fetched.");
        if (hasForms) warnings.add("HTML <form> element detected and disabled.");

        return new HtmlSecuritySummary(hasScripts, hasIframes, hasExternalRefs, hasEventHandlers, hasForms, warnings);
    }

    public String extractDocumentText(Document doc) {
        Document clone = doc.clone();
        clone.select("script, style, noscript, iframe, object, embed, applet, form, link, base, meta").remove();
        StringBuilder sb = new StringBuilder();
        walkTextBlocks(clone.body() != null ? clone.body() : clone, sb, 0);
        String out = sb.toString()
                .replace('\u00A0', ' ')
                .replaceAll("[ \\t]+", " ")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
        return out;
    }

    private void walkTextBlocks(Element el, StringBuilder sb, int depth) {
        if (depth > MAX_NESTING_DEPTH) return;
        String tag = el.tagName().toLowerCase(Locale.ROOT);
        boolean block = Set.of("div", "p", "h1", "h2", "h3", "h4", "h5", "h6", "tr", "li", "br", "hr", "section", "article", "header", "footer", "dt", "dd").contains(tag);
        if (block && sb.length() > 0 && sb.charAt(sb.length() - 1) != '\n') {
            sb.append('\n');
        }
        if (tag.equals("td") || tag.equals("th")) {
            String t = cleanText(el.text());
            if (!t.isEmpty()) {
                if (sb.length() > 0 && sb.charAt(sb.length() - 1) != '\n') sb.append(" | ");
                sb.append(t);
            }
            return;
        }
        for (var node : el.childNodes()) {
            if (node instanceof org.jsoup.nodes.TextNode tn) {
                String t = cleanText(tn.text());
                if (!t.isEmpty()) {
                    sb.append(t).append(' ');
                }
            } else if (node instanceof Element child) {
                walkTextBlocks(child, sb, depth + 1);
            }
        }
        if (block && sb.length() > 0 && sb.charAt(sb.length() - 1) != '\n') {
            sb.append('\n');
        }
    }

    public List<HtmlTable> extractTables(Document doc) {
        Elements allTables = doc.select("table");
        List<HtmlTable> out = new ArrayList<>();
        int tableIdx = 0;
        for (Element table : allTables) {
            if (tableIdx >= MAX_TABLES) break;
            if (nestingDepth(table) > MAX_NESTING_DEPTH) continue;
            String sectionHeading = findNearestHeading(table);
            String tablePath = buildDomPath(table);
            Elements trs = directTableRows(table);
            if (trs.isEmpty()) continue;

            // Expand rowspan/colspan into a deterministic 2D matrix
            List<List<HtmlTableCell>> grid = new ArrayList<>();
            Map<String, String> occupied = new LinkedHashMap<>();
            int rIdx = 0;
            for (Element tr : trs) {
                if (rIdx >= MAX_ROWS_PER_TABLE) break;
                List<HtmlTableCell> rowCells = new ArrayList<>();
                int cIdx = 0;
                for (Element cell : tr.children()) {
                    String tag = cell.tagName().toLowerCase(Locale.ROOT);
                    if (!tag.equals("td") && !tag.equals("th")) continue;
                    while (occupied.containsKey(rIdx + ":" + cIdx) && cIdx < MAX_COLS_PER_TABLE) {
                        rowCells.add(new HtmlTableCell(occupied.get(rIdx + ":" + cIdx), rIdx, cIdx, buildDomPath(cell)));
                        cIdx++;
                    }
                    if (cIdx >= MAX_COLS_PER_TABLE) break;
                    int rowspan = parseSpan(cell.attr("rowspan"));
                    int colspan = parseSpan(cell.attr("colspan"));
                    // Exclude text belonging strictly to nested child tables so parent cells don't duplicate child data
                    String cellText = extractCellOwnText(cell);
                    String cPath = buildDomPath(cell);
                    for (int cs = 0; cs < colspan && (cIdx + cs) < MAX_COLS_PER_TABLE; cs++) {
                        rowCells.add(new HtmlTableCell(cellText, rIdx, cIdx + cs, cPath));
                        for (int rs = 1; rs < rowspan && (rIdx + rs) < MAX_ROWS_PER_TABLE; rs++) {
                            occupied.put((rIdx + rs) + ":" + (cIdx + cs), cellText);
                        }
                    }
                    cIdx += colspan;
                }
                while (occupied.containsKey(rIdx + ":" + cIdx) && cIdx < MAX_COLS_PER_TABLE) {
                    rowCells.add(new HtmlTableCell(occupied.get(rIdx + ":" + cIdx), rIdx, cIdx, tablePath + "/tr[" + rIdx + "]"));
                    cIdx++;
                }
                if (!rowCells.isEmpty()) {
                    grid.add(rowCells);
                }
                rIdx++;
            }
            if (!grid.isEmpty()) {
                out.add(new HtmlTable(tableIdx, sectionHeading, tablePath, grid));
                tableIdx++;
            }
        }
        return out;
    }

    public List<HtmlKvPair> extractKeyValuePairs(Document doc, List<HtmlTable> tables) {
        List<HtmlKvPair> kvs = new ArrayList<>();
        // 1. From tables (2-col rows and paired 4-col/6-col rows)
        for (HtmlTable tbl : tables) {
            for (List<HtmlTableCell> row : tbl.rows()) {
                if (row.size() == 2) {
                    String k = cleanKey(row.get(0).text());
                    String v = cleanText(row.get(1).text());
                    if (isPlausibleKey(k) && !v.isEmpty() && !k.equalsIgnoreCase(v)) {
                        kvs.add(new HtmlKvPair(k, v, tbl.sectionHeading(), row.get(1).domPath(),
                                tbl.tableIndex(), row.get(1).rowIndex(), row.get(1).colIndex(), k + ": " + v));
                    }
                } else if (row.size() >= 4 && row.size() % 2 == 0) {
                    for (int i = 0; i < row.size(); i += 2) {
                        String k = cleanKey(row.get(i).text());
                        String v = cleanText(row.get(i + 1).text());
                        if (isPlausibleKey(k) && !v.isEmpty() && !k.equalsIgnoreCase(v) && !looksLikeColumnHeader(row)) {
                            kvs.add(new HtmlKvPair(k, v, tbl.sectionHeading(), row.get(i + 1).domPath(),
                                    tbl.tableIndex(), row.get(i + 1).rowIndex(), row.get(i + 1).colIndex(), k + ": " + v));
                        }
                    }
                }
            }
        }
        // 2. From <dl><dt><dd>
        for (Element dt : doc.select("dl > dt")) {
            Element dd = dt.nextElementSibling();
            if (dd != null && dd.tagName().equalsIgnoreCase("dd")) {
                String k = cleanKey(dt.text());
                String v = cleanText(dd.text());
                if (isPlausibleKey(k) && !v.isEmpty()) {
                    kvs.add(new HtmlKvPair(k, v, findNearestHeading(dt), buildDomPath(dd),
                            null, null, null, k + ": " + v));
                }
            }
        }
        // 3. From visible colon-separated text lines
        String text = extractDocumentText(doc);
        for (String line : text.split("\\n")) {
            int colon = line.indexOf(':');
            if (colon > 1 && colon < 48) {
                String k = cleanKey(line.substring(0, colon));
                String v = cleanText(line.substring(colon + 1));
                if (isPlausibleKey(k) && !v.isEmpty() && !v.contains("|")) {
                    kvs.add(new HtmlKvPair(k, v, null, "body/text", null, null, null, cleanText(line)));
                }
            }
        }
        return kvs;
    }

    public String classifyHtmlReport(Document doc, String visibleText, String filename) {
        String title = cleanText(doc.title());
        String headings = cleanText(doc.select("h1, h2, h3").text());
        String combined = (title + " " + headings + " " + visibleText.substring(0, Math.min(visibleText.length(), 4000))).toLowerCase(Locale.ROOT);
        String fname = filename == null ? "" : filename.toLowerCase(Locale.ROOT);

        boolean hasCrif = combined.contains("crif") || combined.contains("high mark") || combined.contains("chm ref") || combined.contains("perform commercial") || combined.contains("perform consumer");
        boolean hasCibil = combined.contains("cibil") || combined.contains("transunion") || combined.contains("msme rank") || CMR_RE.matcher(combined).find();
        boolean hasCommercialSignals = combined.contains("commercial credit information report")
                || combined.contains("commercial credit report")
                || combined.contains("commercial report")
                || combined.contains("commercial summary")
                || combined.contains("msme rank")
                || combined.contains("cmr-")
                || combined.contains("cmr ")
                || combined.contains("borrower name")
                || combined.contains("company name")
                || combined.contains("firm name")
                || combined.contains("credit facilities")
                || combined.contains("perform commercial");
        boolean hasPersonalSignals = combined.contains("consumer credit information report")
                || combined.contains("personal credit report")
                || combined.contains("consumer name")
                || combined.contains("cibil transunion score")
                || combined.contains("perform consumer")
                || (combined.contains("date of birth") && combined.contains("cibil score"));

        if (hasCibil && !hasCrif) {
            if (hasCommercialSignals && !hasPersonalSignals) return "COMMERCIAL_CIBIL";
            if (hasPersonalSignals && !hasCommercialSignals) return "PERSONAL_CIBIL";
            if (hasCommercialSignals) return "COMMERCIAL_CIBIL";
            if (hasPersonalSignals) return "PERSONAL_CIBIL";
            return fname.contains("firm") || fname.contains("commercial") ? "COMMERCIAL_CIBIL" : "PERSONAL_CIBIL";
        }
        if (hasCrif && !hasCibil) {
            if (hasCommercialSignals && !hasPersonalSignals) return "COMMERCIAL_CRIF";
            if (hasPersonalSignals && !hasCommercialSignals) return "PERSONAL_CRIF";
            return fname.contains("commercial") ? "COMMERCIAL_CRIF" : "PERSONAL_CRIF";
        }
        if (combined.contains("goods and services tax") || combined.contains("gstin") && combined.contains("principal place of business")) {
            return "GST_CERTIFICATE";
        }
        if (combined.contains("udyam registration certificate") || combined.contains("udyam registration number")) {
            return "UDYAM_CERTIFICATE";
        }
        if (fname.contains("cibil")) return fname.contains("commercial") ? "COMMERCIAL_CIBIL" : "PERSONAL_CIBIL";
        if (fname.contains("crif") || fname.contains("cirf")) return fname.contains("commercial") ? "COMMERCIAL_CRIF" : "PERSONAL_CRIF";
        return "UNKNOWN_DOCUMENT";
    }

    public List<EmbeddedImage> extractEmbeddedImages(Document doc, List<String> warnings) {
        List<EmbeddedImage> out = new ArrayList<>();
        for (Element img : doc.select("img[src]")) {
            String src = img.attr("src").trim();
            if (src.isEmpty()) continue;
            if (EXTERNAL_URL_RE.matcher(src).find()) {
                warnings.add("Blocked remote image download: " + (src.length() > 60 ? src.substring(0, 60) + "..." : src));
                continue;
            }
            Matcher m = DATA_URI_IMG_RE.matcher(src);
            if (!m.matches()) {
                continue;
            }
            String sub = m.group(1).toLowerCase(Locale.ROOT);
            String b64 = m.group(2).replaceAll("\\s+", "");
            byte[] decoded;
            try {
                decoded = Base64.getDecoder().decode(b64);
            } catch (IllegalArgumentException ex) {
                warnings.add("Invalid base64 image ignored at " + buildDomPath(img));
                continue;
            }
            if (decoded.length == 0 || decoded.length > MAX_EMBEDDED_IMAGE_BYTES) {
                warnings.add("Embedded image skipped (empty or > 5 MB) at " + buildDomPath(img));
                continue;
            }
            if (!hasValidImageMagic(sub, decoded)) {
                warnings.add("Embedded image failed magic-byte validation at " + buildDomPath(img));
                continue;
            }
            String ext = sub.equals("jpeg") ? ".jpg" : "." + sub;
            out.add(new EmbeddedImage("image/" + sub, ext, decoded, buildDomPath(img), cleanText(img.attr("alt"))));
        }
        return out;
    }

    public String buildSanitizedPreview(Document doc) {
        String text = extractDocumentText(doc);
        if (text.length() > 8000) {
            return text.substring(0, 8000) + "\n... [preview truncated]";
        }
        return text;
    }

    public HtmlExtractionOutcome processHtmlDocument(
            String documentId,
            String filename,
            byte[] rawBytes,
            String sha256,
            OcrServiceClient ocrClient
    ) {
        long startedNs = System.nanoTime();
        String cacheKey = sha256 != null && !sha256.isBlank() ? sha256 : null;
        if (cacheKey != null) {
            HtmlExtractionOutcome cached = parseCache.get(cacheKey);
            if (cached != null) {
                InternalDocumentResultDto r = cached.resultDto();
                List<SemanticCandidateDto> rebound = r.candidates().stream()
                        .map(c -> new SemanticCandidateDto(
                                c.semanticField(), c.entityType(), c.value(), c.rawValue(), c.pageNumber(),
                                c.evidence(), c.extractionMethod(), c.ocrConfidence(), c.modelConfidence(),
                                c.modelVersion(), c.boundingBox(), c.documentType(), c.validationStatus(),
                                c.sourceLabel(), c.sourceTable(), c.pageWidth(), c.pageHeight(),
                                c.identityMatchStatus(), c.templateId(), c.cardType(), c.ocrEngine(),
                                c.semanticLabel(), sha256, c.sectionHeading(), c.domPath(),
                                c.tableIndex(), c.rowIndex(), c.columnIndex()
                        ))
                        .toList();
                InternalDocumentResultDto copied = new InternalDocumentResultDto(
                        documentId, filename, r.documentType(), r.totalPages(), r.processedPages(),
                        r.failedPages(), r.textChars(), r.ocrEngine(),
                        (System.nanoTime() - startedNs) / 1_000_000.0,
                        rebound, r.pageClassifications(), r.creditReportFacts(), r.backgroundFacts(),
                        r.warnings(), r.errors()
                );
                return new HtmlExtractionOutcome(copied, cached.extractionMethod(), cached.validationStatus(),
                        cached.sanitizedPreview(), cached.warnings());
            }
        }

        Document doc = parseHtmlDocument(rawBytes, filename);
        HtmlSecuritySummary security = inspectAndSanitizeSecurity(doc);
        List<String> warnings = new ArrayList<>(security.warnings());
        List<String> errors = new ArrayList<>();

        String visibleText = extractDocumentText(doc);
        List<HtmlTable> tables = extractTables(doc);
        List<HtmlKvPair> kvs = extractKeyValuePairs(doc, tables);
        String docType = classifyHtmlReport(doc, visibleText, filename);
        String sanitizedPreview = buildSanitizedPreview(doc);

        List<SemanticCandidateDto> candidates = new ArrayList<>();
        List<CreditReportFactsDto> creditFactsList = new ArrayList<>();
        String extractionMethod = METHOD_DIRECT;

        boolean isCredit = docType.equals("COMMERCIAL_CIBIL") || docType.equals("PERSONAL_CIBIL")
                || docType.equals("COMMERCIAL_CRIF") || docType.equals("PERSONAL_CRIF");

        if (isCredit) {
            boolean isCibil = docType.endsWith("_CIBIL");
            boolean isCommercial = docType.startsWith("COMMERCIAL_");
            String bureau = isCibil ? "CIBIL" : "CRIF";
            String scope = isCommercial ? "COMMERCIAL" : "PERSONAL";

            String subjectName = extractSubjectName(isCommercial, kvs, visibleText);
            HtmlKvPair scoreKv = extractScoreOrRank(bureau, scope, kvs, visibleText);
            HtmlKvPair dateKv = extractReportDate(bureau, scope, kvs, visibleText);
            HtmlKvPair refKv = extractReferenceNumber(bureau, scope, kvs, visibleText);
            String pan = extractPan(kvs, visibleText);
            String dob = extractDob(kvs, visibleText);

            // Embedded-image OCR fallback ONLY when essential score/rank is missing in DOM text
            if (scoreKv == null && ocrClient != null) {
                List<EmbeddedImage> images = extractEmbeddedImages(doc, warnings);
                for (int i = 0; i < images.size(); i++) {
                    EmbeddedImage img = images.get(i);
                    var ocrRes = ocrClient.ocrImageBytes("embedded_" + i + img.extension(), img.bytes());
                    if (ocrRes != null && ocrRes.text() != null && !ocrRes.text().isBlank()) {
                        HtmlKvPair ocrScore = extractScoreOrRank(bureau, scope, List.of(), ocrRes.text());
                        if (ocrScore != null) {
                            scoreKv = new HtmlKvPair(ocrScore.key(), ocrScore.value(), "Embedded Image", img.domPath(),
                                    null, null, null, ocrRes.text().trim());
                            extractionMethod = METHOD_EMBEDDED_OCR;
                            if (dateKv == null) {
                                HtmlKvPair ocrDate = extractReportDate(bureau, scope, List.of(), ocrRes.text());
                                if (ocrDate != null) dateKv = ocrDate;
                            }
                            break;
                        }
                    }
                }
            }

            // Build account details & summary facts (strictly deduplicated!)
            CreditReportFactsDto facts = extractAccountDetails(
                    docType, bureau, scope, filename, sha256, subjectName, pan, dob,
                    scoreKv != null ? scoreKv.value() : null,
                    dateKv != null ? dateKv.value() : null,
                    refKv != null ? refKv.value() : null,
                    tables, kvs, visibleText, warnings
            );
            creditFactsList.add(facts);

            if (subjectName != null) {
                candidates.add(htmlCandidate(
                        isCommercial ? "FIRM_NAME" : "PROP_NAME",
                        isCommercial ? "FIRM" : "PROPRIETOR",
                        subjectName, subjectName,
                        "Subject Name: " + subjectName, extractionMethod, docType, null,
                        sha256, findSection(kvs, "name"), findDomPath(kvs, "name"),
                        findTableIdx(kvs, "name"), findRowIdx(kvs, "name"), findColIdx(kvs, "name")
                ));
            }
            if (scoreKv != null) {
                String semField = isCibil
                        ? (isCommercial ? "COMM_CIBIL_RANK" : "PERS_CIBIL_SCORE")
                        : (isCommercial ? "COMM_CRIF_SCORE" : "PERS_CRIF_SCORE");
                String valStatus = (!isCommercial && !scoreKv.value().matches("[3-8]\\d{2}|900"))
                        ? "REVIEW_REQUIRED" : null;
                candidates.add(htmlCandidate(
                        semField, isCommercial ? "FIRM" : "PROPRIETOR",
                        scoreKv.value(), scoreKv.rawText(),
                        scoreKv.rawText(), extractionMethod, docType, valStatus,
                        sha256, scoreKv.sectionHeading(), scoreKv.domPath(),
                        scoreKv.tableIndex(), scoreKv.rowIndex(), scoreKv.colIndex()
                ));
            } else {
                warnings.add("Score/Rank missing in " + filename);
            }
            if (dateKv != null) {
                String semDate = isCibil
                        ? (isCommercial ? "COMM_CIBIL_DATE" : "PERS_CIBIL_DATE")
                        : (isCommercial ? "COMM_CRIF_DATE" : "PERS_CRIF_DATE");
                candidates.add(htmlCandidate(
                        semDate, isCommercial ? "FIRM" : "PROPRIETOR",
                        dateKv.value(), dateKv.rawText(),
                        dateKv.rawText(), extractionMethod, docType, null,
                        sha256, dateKv.sectionHeading(), dateKv.domPath(),
                        dateKv.tableIndex(), dateKv.rowIndex(), dateKv.colIndex()
                ));
            } else {
                warnings.add("Report date missing in " + filename);
            }
            if (pan != null && !isCommercial) {
                candidates.add(htmlCandidate(
                        "PROP_PAN", "PROPRIETOR", pan, pan,
                        "PAN: " + maskPan(pan), extractionMethod, docType, null,
                        sha256, findSection(kvs, "pan"), findDomPath(kvs, "pan"),
                        findTableIdx(kvs, "pan"), findRowIdx(kvs, "pan"), findColIdx(kvs, "pan")
                ));
            }
            if (dob != null && !isCommercial) {
                candidates.add(htmlCandidate(
                        "PROP_DOB", "PROPRIETOR", dob, dob,
                        "DOB: " + dob, extractionMethod, docType, null,
                        sha256, findSection(kvs, "birth"), findDomPath(kvs, "birth"),
                        findTableIdx(kvs, "birth"), findRowIdx(kvs, "birth"), findColIdx(kvs, "birth")
                ));
            }
            if (!isCommercial) {
                // Multi-document personal information extraction from HTML DOM key-value pairs & visible text
                StringBuilder kvLines = new StringBuilder();
                for (HtmlKvPair kv : kvs) {
                    if (kv.key() != null && kv.value() != null && !kv.value().isBlank()) {
                        kvLines.append(kv.key().trim()).append(": ").append(kv.value().trim()).append('\n');
                    }
                }
                kvLines.append('\n').append(visibleText);
                ExtractedPersonalInfo htmlPInfo = personalInfoService.extractFromText(
                        kvLines.toString(), documentId, filename, docType, 1, extractionMethod
                );
                for (PersonalInfoItem item : htmlPInfo.items()) {
                    // Avoid duplicate PROP_NAME/PROP_PAN/PROP_DOB if already added with DOM metadata
                    boolean dup = candidates.stream().anyMatch(c ->
                            c.semanticField().equals(item.semanticField())
                                    && c.value() != null && c.value().equalsIgnoreCase(item.value()));
                    if (!dup) {
                        candidates.add(htmlCandidate(
                                item.semanticField(), "PROPRIETOR", item.value(), item.value(),
                                item.evidence(), extractionMethod, docType, null,
                                sha256, "Personal Information", null, null, null, null
                        ));
                    }
                }
            }
        }

        // If essential data is missing AND file had risky JS/iframes/remote resources, explicitly flag REVIEW_REQUIRED
        boolean missingEssential = isCredit && creditFactsList.stream()
                .allMatch(f -> f.scoreOrRank() == null || f.reportDate() == null);
        String validationStatus = (missingEssential && security.hasRiskyActiveContent()) || missingEssential
                ? "REVIEW_REQUIRED"
                : "VALIDATED";

        double durationMs = (System.nanoTime() - startedNs) / 1_000_000.0;
        PageClassificationDto cls = new PageClassificationDto(1, docType, List.of(docType), 0.92,
                List.of("Jsoup DOM parse (" + extractionMethod + ")"));
        InternalDocumentResultDto resultDto = new InternalDocumentResultDto(
                documentId, filename, docType,
                1, 1, 0, visibleText.length(), extractionMethod, durationMs,
                candidates, List.of(cls), creditFactsList, List.of(), warnings, errors
        );
        HtmlExtractionOutcome outcome = new HtmlExtractionOutcome(resultDto, extractionMethod, validationStatus, sanitizedPreview, warnings);
        if (cacheKey != null) {
            parseCache.put(cacheKey, outcome);
        }
        return outcome;
    }

    public CreditReportFactsDto extractAccountDetails(
            String docType,
            String bureau,
            String scope,
            String filename,
            String sha256,
            String subjectName,
            String pan,
            String dob,
            String scoreOrRank,
            String reportDate,
            String reportReference,
            List<HtmlTable> tables,
            List<HtmlKvPair> kvs,
            String visibleText,
            List<String> warnings
    ) {
        Integer totalAccts = findIntKv(kvs, "total accounts", "total credit facilities", "total facilities", "number of accounts", "accounts total", "total");
        Integer activeAccts = findIntKv(kvs, "active accounts", "open accounts", "active credit facilities", "open credit facilities", "live accounts");
        Integer closedAccts = findIntKv(kvs, "closed accounts", "closed credit facilities", "closed facilities", "zero balance");
        Integer overdueAccts = findIntKv(kvs, "overdue accounts", "no. of overdue accounts", "number of overdue accounts", "accounts with overdue");
        Integer writtenOff = findIntKv(kvs, "written-off accounts", "written off accounts", "write-off accounts");
        Integer settled = findIntKv(kvs, "settled accounts", "restructured / settled accounts");
        Integer enquiries = findIntKv(kvs, "total enquiries", "number of enquiries", "credit enquiries");

        String sanctioned = findAmountKv(kvs, "total sanctioned amount", "total sanctioned", "sanctioned amount", "high cr/sanc. amt", "high cr/sanc. amt.");
        String creditLimit = findAmountKv(kvs, "total credit limit", "credit limit", "sanctioned limit");
        String outstanding = findAmountKv(kvs, "total outstanding amount", "total outstanding", "total current balance", "current balance", "outstanding balance", "outstanding amount", "total balance", "current");
        String currentOverdue = findAmountKv(kvs, "total overdue amount", "total overdue", "current overdue", "overdue amount", "amount overdue", "overdue balance", "overdue");

        // Fallback for TransUnion CIBIL Consumer CIR HTML where "ACCOUNT SUMMARY" places labels, ":" and values in separate elements
        if (visibleText != null && visibleText.toUpperCase(Locale.ROOT).contains("ACCOUNT SUMMARY")
                && (totalAccts == null || activeAccts == null || outstanding == null)) {
            int sumIdx = visibleText.toUpperCase(Locale.ROOT).indexOf("ACCOUNT SUMMARY");
            String sumBlk = visibleText.substring(sumIdx, Math.min(visibleText.length(), sumIdx + 900));
            if (totalAccts == null) {
                Matcher mt = Pattern.compile("(?is)\\bTotal\\s*[:\\n]+\\s*(\\d{1,4})\\b").matcher(sumBlk);
                if (mt.find()) totalAccts = Integer.parseInt(mt.group(1));
            }
            if (closedAccts == null) {
                Matcher mz = Pattern.compile("(?is)\\bZero\\s+balance\\s*[:\\n]+\\s*(\\d{1,4})\\b").matcher(sumBlk);
                if (mz.find()) closedAccts = Integer.parseInt(mz.group(1));
            }
            if (outstanding == null) {
                Matcher mc = Pattern.compile("(?is)\\bCurrent\\s*[:\\n]+\\s*(?:₹|Rs\\.?|INR)?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)").matcher(sumBlk);
                if (mc.find()) outstanding = mc.group(1);
            }
            if (currentOverdue == null) {
                Matcher mo = Pattern.compile("(?is)\\bOverdue\\s*[:\\n]+\\s*(?:₹|Rs\\.?|INR)?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)").matcher(sumBlk);
                if (mo.find()) currentOverdue = mo.group(1);
            }
        }
        if (activeAccts == null && totalAccts != null && closedAccts != null && closedAccts <= totalAccts) {
            activeAccts = totalAccts - closedAccts;
        }
        String historicalOverdue = findAmountKv(kvs, "historical overdue", "max overdue", "highest overdue");
        String suitFiled = findStatusKv(kvs, "suit filed status", "suit filed");
        String wilfulDefault = findStatusKv(kvs, "wilful default status", "wilful default");
        String assetClass = findStatusKv(kvs, "asset classification", "irac status");
        String amountUnit = detectAmountUnit(visibleText);

        String totalsSource = (totalAccts != null || activeAccts != null || outstanding != null)
                ? "REPORT_SUMMARY_TABLE" : null;

        // Parse & deduplicate detailed account rows across HTML tables
        List<HtmlAccountRecord> uniqueAccounts = extractUniqueAccountRecords(tables);
        if (!uniqueAccounts.isEmpty() && (totalAccts == null || activeAccts == null || outstanding == null)) {
            if (totalAccts == null) {
                totalAccts = uniqueAccounts.size();
                totalsSource = "ACCOUNT_RECORDS_AGGREGATED";
            }
            if (activeAccts == null) {
                activeAccts = (int) uniqueAccounts.stream().filter(a -> "OPEN".equals(a.status())).count();
                totalsSource = "ACCOUNT_RECORDS_AGGREGATED";
            }
            if (closedAccts == null) {
                int closed = (int) uniqueAccounts.stream().filter(a -> "CLOSED".equals(a.status())).count();
                if (closed > 0 || (activeAccts != null && totalAccts != null && activeAccts + closed == totalAccts)) {
                    closedAccts = closed;
                }
            }
            if (outstanding == null) {
                BigDecimal sum = BigDecimal.ZERO;
                boolean any = false;
                for (HtmlAccountRecord rec : uniqueAccounts) {
                    if (rec.outstanding() != null) {
                        sum = sum.add(rec.outstanding());
                        any = true;
                    }
                }
                if (any) {
                    outstanding = sum.stripTrailingZeros().toPlainString();
                    totalsSource = "ACCOUNT_RECORDS_AGGREGATED";
                }
            }
            if (currentOverdue == null) {
                BigDecimal ovSum = BigDecimal.ZERO;
                boolean anyOv = false;
                for (HtmlAccountRecord rec : uniqueAccounts) {
                    if (rec.overdue() != null) {
                        ovSum = ovSum.add(rec.overdue());
                        anyOv = true;
                    }
                }
                if (anyOv) {
                    currentOverdue = ovSum.stripTrailingZeros().toPlainString();
                }
            }
        }

        if (totalAccts == null && activeAccts != null && closedAccts != null) {
            totalAccts = activeAccts + closedAccts;
        }
        if (totalAccts != null && activeAccts != null && activeAccts > totalAccts) {
            warnings.add("Active/open accounts (" + activeAccts + ") exceed total accounts (" + totalAccts + "); cleared active count.");
            activeAccts = null;
        }

        Integer maxDpd = extractMaxDpd(visibleText);
        List<String> adverse = new ArrayList<>();
        if (assetClass != null && !assetClass.equalsIgnoreCase("Standard") && !assetClass.equalsIgnoreCase("STD") && !isHeaderNoise(assetClass)) {
            adverse.add(assetClass);
        }
        if (writtenOff != null && writtenOff > 0) adverse.add("Written-off");
        if (settled != null && settled > 0) adverse.add("Settled");
        if (suitFiled != null) adverse.add("Suit Filed");
        if (wilfulDefault != null) adverse.add("Wilful Default");

        String bodyText = LEGEND_CUTOFF_RE.split(visibleText == null ? "" : visibleText, 2)[0];
        BigDecimal histDec = currencyFormatter.parseAmount(historicalOverdue, amountUnit);
        boolean histDetected = (maxDpd != null && maxDpd > 0)
                || (histDec != null && histDec.compareTo(BigDecimal.ZERO) > 0)
                || HIST_POS_RE.matcher(bodyText).find()
                || (writtenOff != null && writtenOff > 0)
                || (settled != null && settled > 0);
        Boolean historicalOverdueDetected = null;
        Boolean historicalOverdueVerifiedAbsent = null;
        if (histDetected) {
            historicalOverdueDetected = Boolean.TRUE;
            historicalOverdueVerifiedAbsent = Boolean.FALSE;
        } else {
            boolean cleanText = HIST_ABSENT_RE.matcher(bodyText).find();
            boolean cleanGrid = CLEAN_DPD_RE.matcher(bodyText).find() && !NONZERO_DPD_RE.matcher(bodyText).find();
            if (cleanText || cleanGrid) {
                historicalOverdueDetected = Boolean.FALSE;
                historicalOverdueVerifiedAbsent = Boolean.TRUE;
            }
        }

        List<String> rawEvidence = new ArrayList<>();
        if (reportReference != null) rawEvidence.add("HTML ref: " + reportReference);
        if (totalsSource != null) rawEvidence.add("Totals source: " + totalsSource);
        if (!uniqueAccounts.isEmpty()) rawEvidence.add("Unique HTML accounts parsed: " + uniqueAccounts.size());

        return new CreditReportFactsDto(
                bureau, scope, subjectName,
                "COMMERCIAL".equals(scope) ? maskPan(pan) : pan,
                dob, reportDate, reportReference, scoreOrRank,
                totalAccts, activeAccts, closedAccts, overdueAccts,
                null, null, creditLimit, sanctioned, outstanding,
                currentOverdue, historicalOverdue,
                historicalOverdueVerifiedAbsent, historicalOverdueDetected,
                enquiries, maxDpd, writtenOff, settled,
                suitFiled, wilfulDefault, assetClass, amountUnit, totalsSource,
                adverse, List.of(), rawEvidence, filename, List.of()
        );
    }

    private List<HtmlAccountRecord> extractUniqueAccountRecords(List<HtmlTable> tables) {
        List<HtmlAccountRecord> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        for (HtmlTable tbl : tables) {
            int acctCol = -1, statusCol = -1, outCol = -1, ovCol = -1;
            int headerRowIdx = -1;
            int bestHeaderScore = 0;
            for (int r = 0; r < Math.min(tbl.rows().size(), 4); r++) {
                List<HtmlTableCell> row = tbl.rows().get(r);
                int candAcct = -1, candStatus = -1, candOut = -1, candOv = -1;
                for (int c = 0; c < row.size(); c++) {
                    String h = row.get(c).text().toLowerCase(Locale.ROOT);
                    if (h.contains("account no") || h.contains("account #") || h.contains("account number") || h.contains("facility no") || h.equals("account id")) {
                        candAcct = c;
                    } else if (h.equals("status") || h.contains("account status")) {
                        candStatus = c;
                    } else if (h.contains("current balance") || h.contains("outstanding") || h.contains("balance amount")) {
                        if (!h.contains("sanction") && !h.contains("limit") && !h.contains("original")) {
                            candOut = c;
                        }
                    } else if (h.contains("overdue")) {
                        if (!h.contains("historical") && !h.contains("past")) {
                            candOv = c;
                        }
                    }
                }
                if (candAcct >= 0 && (candStatus >= 0 || candOut >= 0)) {
                    int score = (candAcct >= 0 ? 1 : 0) + (candStatus >= 0 ? 1 : 0)
                            + (candOut >= 0 ? 2 : 0) + (candOv >= 0 ? 1 : 0);
                    if (score >= bestHeaderScore) {
                        bestHeaderScore = score;
                        acctCol = candAcct;
                        statusCol = candStatus;
                        outCol = candOut;
                        ovCol = candOv;
                        headerRowIdx = r;
                    }
                }
            }
            if (headerRowIdx < 0) continue;

            for (int r = headerRowIdx + 1; r < tbl.rows().size(); r++) {
                List<HtmlTableCell> row = tbl.rows().get(r);
                if (acctCol >= row.size()) continue;
                String acctId = cleanText(row.get(acctCol).text());
                if (acctId.isEmpty()) continue;
                String lowId = acctId.toLowerCase(Locale.ROOT);
                // Skip repeated headers or summary total rows
                if (lowId.contains("account no") || lowId.contains("account #") || lowId.equals("total") || lowId.startsWith("total ")) {
                    continue;
                }
                String stRaw = (statusCol >= 0 && statusCol < row.size()) ? cleanText(row.get(statusCol).text()).toLowerCase(Locale.ROOT) : "";
                String normStatus = (stRaw.contains("open") || stRaw.contains("active") || stRaw.contains("live"))
                        ? "OPEN"
                        : (stRaw.contains("closed") ? "CLOSED" : (stRaw.isEmpty() ? null : stRaw.toUpperCase(Locale.ROOT)));
                BigDecimal outAmt = (outCol >= 0 && outCol < row.size()) ? currencyFormatter.parseAmount(row.get(outCol).text(), "INR") : null;
                BigDecimal ovAmt = (ovCol >= 0 && ovCol < row.size()) ? currencyFormatter.parseAmount(row.get(ovCol).text(), "INR") : null;

                String dedupKey = acctId.toUpperCase(Locale.ROOT) + "|" + (normStatus == null ? "" : normStatus) + "|" + (outAmt == null ? "" : outAmt.stripTrailingZeros().toPlainString());
                if (seen.add(dedupKey)) {
                    out.add(new HtmlAccountRecord(acctId.toUpperCase(Locale.ROOT), normStatus, outAmt, ovAmt,
                            tbl.tableIndex(), r, tbl.sectionHeading(), row.get(acctCol).domPath(), acctId + " " + stRaw));
                }
            }
        }
        return out;
    }

    private String extractSubjectName(boolean isCommercial, List<HtmlKvPair> kvs, String text) {
        List<String> keys = isCommercial
                ? List.of("borrower name", "company name", "entity name", "firm name", "name of borrower", "name")
                : List.of("consumer name", "applicant name", "customer name", "borrower name", "name");
        for (String key : keys) {
            for (HtmlKvPair kv : kvs) {
                String k = kv.key().toLowerCase(Locale.ROOT);
                if (k.equals(key) || (key.length() > 4 && k.contains(key))) {
                    String val = cleanText(kv.value());
                    if (isCommercial ? isValidEntityName(val) : PersonalInfoExtractionService.isPlausiblePersonName(val)) {
                        return val;
                    }
                }
            }
        }
        if (text != null && !text.isBlank()) {
            Matcher m = Pattern.compile(
                    "(?im)^\\s*(?:consumer|applicant|customer|borrower)\\s+name\\s*[:\\-]\\s*([A-Za-z][A-Za-z .']{2,75})$"
            ).matcher(text);
            while (m.find()) {
                String cand = cleanText(m.group(1));
                if (isCommercial ? isValidEntityName(cand) : PersonalInfoExtractionService.isPlausiblePersonName(cand)) {
                    return cand;
                }
            }
        }
        return null;
    }

    private boolean isValidEntityName(String val) {
        if (val == null || val.length() < 3) return false;
        String low = val.toLowerCase(Locale.ROOT);
        return !low.contains("transunion") && !low.contains("d.o.b") && !low.contains("date of birth")
                && !low.contains("occupation code");
    }

    private static final Pattern SCORE_LEGEND_RE = Pattern.compile(
            "(?i)(?:\\b300\\s*[-–to]+\\s*900\\b|ranges?\\s+from\\s+300|between\\s+300|minimum\\s+score|maximum\\s+score|score\\s+range|scoring\\s+factor|risk\\s+band|example\\s+score|explanation)"
    );

    private static final Pattern REF_STOP_BOUNDARY_RE = Pattern.compile(
            "(?i)\\s+(?:prepared\\s+for|bank\\s+name|bank|application\\s+id|app\\s+id|date\\s+of\\s+request|request\\s+date|report\\s+date|date\\s+of\\s+issue|issue\\s+date|order\\s+date|date|time|borrower|applicant|member|consumer|name)\\b"
    );

    private HtmlKvPair extractScoreOrRank(String bureau, String scope, List<HtmlKvPair> kvs, String text) {
        boolean isCibil = "CIBIL".equalsIgnoreCase(bureau);
        boolean isCommercial = "COMMERCIAL".equalsIgnoreCase(scope);

        if (isCibil && isCommercial) {
            HtmlKvPair kv = findFirstKv(kvs, "cibil msme rank", "msme rank", "cibil rank");
            if (kv != null) {
                Matcher mc = CMR_RE.matcher(kv.value());
                if (mc.find()) {
                    return new HtmlKvPair(kv.key(), "CMR-" + mc.group(1), kv.sectionHeading(), kv.domPath(),
                            kv.tableIndex(), kv.rowIndex(), kv.colIndex(), kv.rawText());
                }
            }
            Matcher mc = CMR_RE.matcher(text);
            if (mc.find()) {
                return new HtmlKvPair("CIBIL MSME Rank", "CMR-" + mc.group(1), null, "body/text", null, null, null, mc.group(0));
            }
            return null;
        }

        String[] labels = isCibil
                ? new String[]{"cibil score", "cibil transunion score(s)", "cibil transunion score", "transunion cibil score", "bureau score", "score value", "credit score", "score"}
                : new String[]{"crif hm score", "crif high mark score", "perform commercial", "perform consumer", "commercial credit score", "personal credit score", "crif score", "credit score", "bureau score", "score value", "score"};
        for (HtmlKvPair kv : kvs) {
            String k = kv.key().toLowerCase(Locale.ROOT);
            if (k.contains("range") || k.contains("reason") || k.contains("min") || k.contains("max")
                    || k.contains("legend") || k.contains("factor") || k.contains("band")
                    || k.contains("example") || k.contains("description") || k.contains("explanation")
                    || k.contains("scale") || k.contains("guideline") || k.contains("tooltip")) {
                continue;
            }
            for (String lbl : labels) {
                if (k.equals(lbl) || k.contains(lbl)) {
                    String rawVal = kv.value();
                    if (rawVal == null || rawVal.isBlank()) continue;
                    // Reject score range legends and explanatory prose
                    if (SCORE_LEGEND_RE.matcher(rawVal).find()) continue;
                    String cleanedVal = rawVal.replaceAll("(?i)\\b300\\s*[-–to]+\\s*900\\b", " ");
                    Matcher sp = SPECIAL_SCORE_RE.matcher(cleanedVal);
                    if (cleanedVal.trim().matches("(?i)(?:NH|N/?A|NO[-\\s]?HIT|NOT\\s+AVAILABLE|-1)") && sp.find()) {
                        return new HtmlKvPair(kv.key(), sp.group(1).toUpperCase(Locale.ROOT), kv.sectionHeading(), kv.domPath(),
                                kv.tableIndex(), kv.rowIndex(), kv.colIndex(), kv.rawText());
                    }
                    Matcher ms = SCORE_3DIGIT_RE.matcher(cleanedVal);
                    if (ms.find()) {
                        String scoreStr = ms.group(1);
                        // Extra guard: if the entire cell is prose (> 35 chars), ignore bare 300/900
                        if ((scoreStr.equals("300") || scoreStr.equals("900")) && rawVal.length() > 35) {
                            continue;
                        }
                        return new HtmlKvPair(kv.key(), scoreStr, kv.sectionHeading(), kv.domPath(),
                                kv.tableIndex(), kv.rowIndex(), kv.colIndex(), kv.rawText());
                    }
                }
            }
        }
        if (text != null && !text.isBlank()) {
            // 1. Explicit CREDITVISION® Score:745 format used in TransUnion CIBIL HTML reports
            if (isCibil) {
                Matcher cv = Pattern.compile("(?i)\\bcreditvision\\s*®?\\s*score\\s*[:\\-]\\s*([3-8]\\d{2}|900)\\b").matcher(text);
                if (cv.find() && !cv.group(1).equals("300") && !cv.group(1).equals("900")) {
                    return new HtmlKvPair("CREDITVISION Score", cv.group(1), "CIBIL Transunion Score(s)", "body/text", null, null, null, cv.group(0).trim());
                }
                // SVG gauge concatenated min+max+score e.g. "300900745"
                Matcher gauge = Pattern.compile("\\b300900([3-8]\\d{2}|900)\\b").matcher(text);
                if (gauge.find()) {
                    return new HtmlKvPair("CIBIL Score Gauge", gauge.group(1), "CIBIL Transunion Score(s)", "body/svg", null, null, null, gauge.group(0));
                }
            }
            // Remove known range legends before fallback scanning
            String sanitized = text.replaceAll("(?i)\\b300\\s*[-–to]+\\s*900\\b", " ");
            Matcher labeled = Pattern.compile("(?is)\\b(?:cibil|crif|high\\s*mark|transunion|creditvision|credit|bureau)\\b[^\\n]{0,40}?score[^\\d\\n]{0,15}([3-8]\\d{2}|900)\\b").matcher(sanitized);
            while (labeled.find()) {
                int start = Math.max(0, labeled.start() - 45);
                int end = Math.min(sanitized.length(), labeled.end() + 45);
                String window = sanitized.substring(start, end);
                if (SCORE_LEGEND_RE.matcher(window).find()) {
                    continue;
                }
                return new HtmlKvPair("Credit Score", labeled.group(1), null, "body/text", null, null, null, labeled.group(0).trim());
            }
        }
        return null;
    }

    private HtmlKvPair extractReportDate(String bureau, String scope, List<HtmlKvPair> kvs, String text) {
        String[] labels;
        if ("CIBIL".equalsIgnoreCase(bureau) && "COMMERCIAL".equalsIgnoreCase(scope)) {
            labels = new String[]{"report order date", "report order dt", "report ordered date", "order date", "report date", "date of report", "report generated date"};
        } else if ("CIBIL".equalsIgnoreCase(bureau)) {
            labels = new String[]{"report date & time", "report date/time", "report date and time", "report generated date", "report date", "date of report", "date and time"};
        } else if ("PERSONAL".equalsIgnoreCase(scope)) {
            // Exact office rule: PCRIFDATE' / GxCRIFDATE' uses Date of Request ONLY (do not silently substitute Date of Issue).
            labels = new String[]{"date of request", "date ofrequest", "request date"};
        } else {
            labels = new String[]{"date of issue", "issue date", "report issue date", "report date"};
        }
        HtmlKvPair kv = findFirstKv(kvs, labels);
        if (kv != null) {
            Matcher md = DATE_RE.matcher(kv.value());
            if (md.find()) {
                LocalDate parsed = normalizationService.parseUnambiguousDate(md.group(1));
                String outDate = parsed != null ? parsed.format(OUT_DATE_FMT) : md.group(1);
                return new HtmlKvPair(kv.key(), outDate, kv.sectionHeading(), kv.domPath(),
                        kv.tableIndex(), kv.rowIndex(), kv.colIndex(), kv.rawText());
            }
        }
        if (text != null && !text.isBlank()) {
            // Support glued "REPORT DATE&TIME:18/04/2026" (no spaces around & or :) in CIBIL HTML headers
            if ("CIBIL".equalsIgnoreCase(bureau) && !"COMMERCIAL".equalsIgnoreCase(scope)) {
                Matcher glued = Pattern.compile("(?i)report\\s*date\\s*(?:&|and|/)\\s*time\\s*[:\\-]?\\s*" + DATE_RE.pattern()).matcher(text);
                if (glued.find()) {
                    LocalDate parsed = normalizationService.parseUnambiguousDate(glued.group(1));
                    String outDate = parsed != null ? parsed.format(OUT_DATE_FMT) : glued.group(1);
                    return new HtmlKvPair("Report Date & Time", outDate, "Report Header", "body/text", null, null, null, glued.group(0).trim());
                }
            }
            for (String lbl : labels) {
                Matcher mt = Pattern.compile("(?i)" + Pattern.quote(lbl) + "\\s*[:\\-]?\\s*" + DATE_RE.pattern()).matcher(text);
                if (mt.find()) {
                    LocalDate parsed = normalizationService.parseUnambiguousDate(mt.group(1));
                    String outDate = parsed != null ? parsed.format(OUT_DATE_FMT) : mt.group(1);
                    return new HtmlKvPair(lbl, outDate, "Report Header", "body/text", null, null, null, mt.group(0).trim());
                }
            }
        }
        return null;
    }

    private HtmlKvPair extractReferenceNumber(String bureau, String scope, List<HtmlKvPair> kvs, String text) {
        String[] labels;
        if ("CIBIL".equalsIgnoreCase(bureau) && "COMMERCIAL".equalsIgnoreCase(scope)) {
            labels = new String[]{"report no", "report number", "report order no", "report order number", "report control number", "control number", "reference number"};
        } else if ("CIBIL".equalsIgnoreCase(bureau)) {
            labels = new String[]{"order no", "order number", "report order no", "control number", "ecn", "reference number"};
        } else {
            labels = new String[]{"ref no", "reference no", "reference number", "chm ref #", "report id", "report reference number", "report reference"};
        }
        HtmlKvPair kv = findFirstKv(kvs, labels);
        if (kv != null) {
            String clean = kv.value().replaceAll("^[\\s:\\-#]+|[\\s:]+$", "").trim();
            // Truncate cleanly at the next adjacent metadata label so unrelated text is never concatenated!
            clean = REF_STOP_BOUNDARY_RE.split(clean)[0].trim().replaceAll("[,;|\\-:]+$", "").trim();
            if (clean.length() >= 3 && clean.matches(".*\\d.*") && !isHeaderNoise(clean)) {
                return new HtmlKvPair(kv.key(), clean.substring(0, Math.min(clean.length(), 64)),
                        kv.sectionHeading(), kv.domPath(), kv.tableIndex(), kv.rowIndex(), kv.colIndex(), kv.rawText());
            }
        }
        return null;
    }

    private String extractPan(List<HtmlKvPair> kvs, String text) {
        HtmlKvPair kv = findFirstKv(kvs, "pan", "pan number", "income tax id", "permanent account number");
        if (kv != null) {
            Matcher m = PAN_RE.matcher(kv.value().toUpperCase(Locale.ROOT));
            if (m.find()) return m.group(1);
        }
        Matcher m = PAN_RE.matcher(text.toUpperCase(Locale.ROOT));
        return m.find() ? m.group(1) : null;
    }

    private String extractDob(List<HtmlKvPair> kvs, String text) {
        HtmlKvPair kv = findFirstKv(kvs, "date of birth", "dob", "dob/age", "birth date");
        if (kv != null) {
            Matcher m = DATE_RE.matcher(kv.value());
            if (m.find()) {
                LocalDate parsed = normalizationService.parseUnambiguousDate(m.group(1));
                return parsed != null ? parsed.format(OUT_DATE_FMT) : m.group(1);
            }
        }
        return null;
    }

    private SemanticCandidateDto htmlCandidate(
            String semanticField, String entityType, String value, String rawValue,
            String evidence, String extractionMethod, String docType, String validationStatus,
            String docHash, String sectionHeading, String domPath,
            Integer tableIdx, Integer rowIdx, Integer colIdx
    ) {
        return new SemanticCandidateDto(
                semanticField, entityType, value, rawValue,
                null, // HTML DOM has no physical page number
                evidence, extractionMethod, 0.96, null, "jsoup-html-v1",
                null, // HTML DOM has no bounding box
                docType, validationStatus, semanticField,
                tableIdx != null ? "Table " + tableIdx : null,
                null, null, null, null, null, extractionMethod, null,
                docHash, sectionHeading, domPath, tableIdx, rowIdx, colIdx
        );
    }

    private Integer findIntKv(List<HtmlKvPair> kvs, String... labels) {
        HtmlKvPair kv = findFirstKv(kvs, labels);
        if (kv == null) return null;
        String v = kv.value().trim();
        if (v.matches("(?i)(?:-|na|n/a|nil|none|--)")) return null;
        Matcher m = Pattern.compile("\\b(\\d{1,5})\\b").matcher(v);
        if (!m.find()) return null;
        int n = Integer.parseInt(m.group(1));
        return (n >= 1900 && n <= 2100) ? null : n;
    }

    private String findAmountKv(List<HtmlKvPair> kvs, String... labels) {
        HtmlKvPair kv = findFirstKv(kvs, labels);
        if (kv == null) return null;
        String v = kv.value().trim();
        if (v.matches("(?i)(?:-|na|n/a|none|--)")) return null;
        BigDecimal parsed = currencyFormatter.parseAmount(v, "INR");
        return parsed == null ? null : v;
    }

    private String findStatusKv(List<HtmlKvPair> kvs, String... labels) {
        HtmlKvPair kv = findFirstKv(kvs, labels);
        if (kv == null) return null;
        String v = kv.value().trim();
        if (v.isEmpty() || Set.of("-", "--", "na", "n/a", "nil", "none", "not applicable", "not reported", "no").contains(v.toLowerCase(Locale.ROOT))) {
            return null;
        }
        return v.length() > 100 ? v.substring(0, 100) : v;
    }

    private HtmlKvPair findFirstKv(List<HtmlKvPair> kvs, String... labels) {
        for (String lbl : labels) {
            String lowLbl = lbl.toLowerCase(Locale.ROOT);
            for (HtmlKvPair kv : kvs) {
                if (kv.key().equalsIgnoreCase(lowLbl)) {
                    return kv;
                }
            }
        }
        for (String lbl : labels) {
            String lowLbl = lbl.toLowerCase(Locale.ROOT);
            for (HtmlKvPair kv : kvs) {
                if (kv.key().toLowerCase(Locale.ROOT).contains(lowLbl)) {
                    return kv;
                }
            }
        }
        return null;
    }

    private String findSection(List<HtmlKvPair> kvs, String keyPart) {
        return kvs.stream().filter(k -> k.key().toLowerCase(Locale.ROOT).contains(keyPart)).map(HtmlKvPair::sectionHeading).filter(s -> s != null).findFirst().orElse(null);
    }

    private String findDomPath(List<HtmlKvPair> kvs, String keyPart) {
        return kvs.stream().filter(k -> k.key().toLowerCase(Locale.ROOT).contains(keyPart)).map(HtmlKvPair::domPath).filter(s -> s != null).findFirst().orElse(null);
    }

    private Integer findTableIdx(List<HtmlKvPair> kvs, String keyPart) {
        return kvs.stream().filter(k -> k.key().toLowerCase(Locale.ROOT).contains(keyPart)).map(HtmlKvPair::tableIndex).filter(s -> s != null).findFirst().orElse(null);
    }

    private Integer findRowIdx(List<HtmlKvPair> kvs, String keyPart) {
        return kvs.stream().filter(k -> k.key().toLowerCase(Locale.ROOT).contains(keyPart)).map(HtmlKvPair::rowIndex).filter(s -> s != null).findFirst().orElse(null);
    }

    private Integer findColIdx(List<HtmlKvPair> kvs, String keyPart) {
        return kvs.stream().filter(k -> k.key().toLowerCase(Locale.ROOT).contains(keyPart)).map(HtmlKvPair::colIndex).filter(s -> s != null).findFirst().orElse(null);
    }

    private String detectAmountUnit(String text) {
        String low = text.toLowerCase(Locale.ROOT);
        if (low.contains("(amounts in lakhs)") || low.contains("in lakhs") || low.contains("in lacs")) return "LAKHS";
        if (low.contains("(amounts in crores)") || low.contains("in crores")) return "CRORES";
        if (low.contains("(amounts in thousands)") || low.contains("in thousands") || low.contains("in '000")) return "THOUSANDS";
        return "INR";
    }

    private Integer extractMaxDpd(String text) {
        int max = 0;
        Matcher m = MAX_DPD_RE.matcher(text);
        while (m.find()) {
            int v = Integer.parseInt(m.group(1));
            if (v > max && v <= 999) max = v;
        }
        return max > 0 ? max : null;
    }

    private boolean isHeaderNoise(String val) {
        return val != null && HEADER_NOISE_RE.matcher(val).find();
    }

    private Elements directTableRows(Element table) {
        Elements rows = new Elements();
        for (Element child : table.children()) {
            String t = child.tagName().toLowerCase(Locale.ROOT);
            if (t.equals("tr")) {
                rows.add(child);
            } else if (t.equals("thead") || t.equals("tbody") || t.equals("tfoot")) {
                for (Element sub : child.children()) {
                    if (sub.tagName().equalsIgnoreCase("tr")) rows.add(sub);
                }
            }
        }
        return rows;
    }

    private String extractCellOwnText(Element cell) {
        if (cell.selectFirst("table") == null) {
            return cleanText(cell.text());
        }
        Element clone = cell.clone();
        clone.select("table").remove();
        return cleanText(clone.text());
    }

    private boolean looksLikeColumnHeader(List<HtmlTableCell> row) {
        String joined = row.stream().map(HtmlTableCell::text).reduce("", (a, b) -> a + " " + b).toLowerCase(Locale.ROOT);
        return joined.contains("account no") && joined.contains("status");
    }

    private int parseSpan(String raw) {
        if (raw == null || raw.isBlank()) return 1;
        try {
            int v = Integer.parseInt(raw.trim());
            return Math.max(1, Math.min(v, MAX_COLS_PER_TABLE));
        } catch (NumberFormatException ex) {
            return 1;
        }
    }

    private int nestingDepth(Element el) {
        int d = 0;
        Element cur = el;
        while (cur != null) {
            d++;
            cur = cur.parent();
        }
        return d;
    }

    private String findNearestHeading(Element el) {
        Element cur = el;
        while (cur != null) {
            Element prev = cur.previousElementSibling();
            while (prev != null) {
                String t = prev.tagName().toLowerCase(Locale.ROOT);
                if (t.matches("h[1-6]")) {
                    return cleanText(prev.text());
                }
                Element innerH = prev.select("h1, h2, h3, h4").last();
                if (innerH != null) {
                    return cleanText(innerH.text());
                }
                prev = prev.previousElementSibling();
            }
            cur = cur.parent();
        }
        return null;
    }

    private String buildDomPath(Element el) {
        List<String> parts = new ArrayList<>();
        Element cur = el;
        int steps = 0;
        while (cur != null && !cur.tagName().equals("#root") && steps < 10) {
            int idx = cur.elementSiblingIndex();
            parts.add(0, cur.tagName().toLowerCase(Locale.ROOT) + "[" + idx + "]");
            cur = cur.parent();
            steps++;
        }
        return String.join("/", parts);
    }

    private boolean hasValidImageMagic(String subType, byte[] data) {
        if (data.length < 4) return false;
        if (subType.equals("png")) {
            return (data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G';
        }
        if (subType.equals("jpeg") || subType.equals("jpg")) {
            return (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF;
        }
        if (subType.equals("bmp")) {
            return data[0] == 'B' && data[1] == 'M';
        }
        if (subType.equals("tiff")) {
            return (data[0] == 'I' && data[1] == 'I' && data[2] == 42) || (data[0] == 'M' && data[1] == 'M' && data[3] == 42);
        }
        return false;
    }

    private String cleanKey(String raw) {
        return cleanText(raw).replaceAll("[:\\-*]+$", "").trim();
    }

    private String cleanText(String raw) {
        if (raw == null) return "";
        return raw.replace('\u00A0', ' ').replaceAll("\\s+", " ").trim();
    }

    private boolean isPlausibleKey(String k) {
        return k.length() >= 2 && k.length() <= 64 && k.matches(".*[A-Za-z].*");
    }

    private String maskPan(String pan) {
        if (pan == null || pan.length() < 10) return pan;
        return pan.substring(0, 2) + "******" + pan.substring(pan.length() - 2);
    }
}

