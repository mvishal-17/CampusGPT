package com.campusgpt.backend.service;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.tika.Tika;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.campusgpt.backend.entity.Document;
import com.campusgpt.backend.entity.DocumentPage;
import com.campusgpt.backend.entity.DocumentProcessingStatus;
import com.campusgpt.backend.repository.DocumentPageRepository;
import com.campusgpt.backend.repository.DocumentRepository;
import com.campusgpt.backend.exception.ResourceNotFoundException;

@Service
public class DocumentProcessingService {

    private static final Logger logger =
            LoggerFactory.getLogger(DocumentProcessingService.class);

    private final DocumentRepository documentRepository;
    private final DocumentPageRepository documentPageRepository;
    private final EmbeddingService embeddingService;
    private final QdrantVectorStoreService qdrantVectorStoreService;
    private final GroqChatService groqChatService;
    private final DocumentStorageService documentStorageService;
    private final String ocrProvider;
    private final String tesseractExecutable;
    private final String tesseractLanguages;
    private final int maxPages;
    private final int ocrDpi;
    private final boolean visionEnabled;
    private final int visionMaxPages;
    private final int visionDpi;
    private final int visionMaxImageDimension;
    private final int visionMaxImageBytes;
    private final int visionSlotWaitSeconds;
    private final Semaphore visionSemaphore;
    private final int maxSegments;
    private final long maxImagePixels;
    private final OfficeDocumentExtractor officeDocumentExtractor = new OfficeDocumentExtractor();

    public DocumentProcessingService(
            DocumentRepository documentRepository,
            DocumentPageRepository documentPageRepository,
            EmbeddingService embeddingService,
            QdrantVectorStoreService qdrantVectorStoreService,
            GroqChatService groqChatService,
            DocumentStorageService documentStorageService,
            @Value("${app.ocr.provider:tesseract}") String ocrProvider,
            @Value("${app.tesseract.executable:tesseract}") String tesseractExecutable,
            @Value("${app.tesseract.languages:eng}") String tesseractLanguages,
            @Value("${app.document-processing.max-pages:100}") int maxPages,
            @Value("${app.document-processing.ocr-dpi:150}") int ocrDpi,
            @Value("${app.document-processing.vision-enabled:true}") boolean visionEnabled,
            @Value("${app.document-processing.vision-max-pages:20}") int visionMaxPages,
            @Value("${app.document-processing.vision-dpi:150}") int visionDpi,
            @Value("${app.document-processing.vision-max-image-dimension:2048}") int visionMaxImageDimension,
            @Value("${app.document-processing.vision-max-image-bytes:5242880}") int visionMaxImageBytes,
            @Value("${app.document-processing.vision-concurrency:2}") int visionConcurrency,
            @Value("${app.document-processing.vision-slot-wait-seconds:30}") int visionSlotWaitSeconds,
            @Value("${app.document-processing.max-segments:50000}") int maxSegments,
            @Value("${app.document-processing.max-image-pixels:100000000}") long maxImagePixels) {
        this.documentRepository = documentRepository;
        this.documentPageRepository = documentPageRepository;
        this.embeddingService = embeddingService;
        this.qdrantVectorStoreService = qdrantVectorStoreService;
        this.groqChatService = groqChatService;
        this.documentStorageService = documentStorageService;
        this.ocrProvider = ocrProvider.trim().toLowerCase(Locale.ROOT);
        if (!List.of("tesseract", "groq", "disabled").contains(this.ocrProvider)) {
            throw new IllegalArgumentException(
                    "OCR provider must be one of: tesseract, groq, disabled");
        }
        this.tesseractExecutable = tesseractExecutable;
        this.tesseractLanguages = tesseractLanguages;
        if (maxPages < 1 || ocrDpi < 1) {
            throw new IllegalArgumentException("Invalid document processing limits");
        }
        this.maxPages = maxPages;
        this.ocrDpi = ocrDpi;
        if (visionMaxPages < 1 || visionDpi < 1 || visionMaxImageDimension < 256
                || visionMaxImageBytes < 1024 || visionConcurrency < 1
                || visionSlotWaitSeconds < 1) {
            throw new IllegalArgumentException("Invalid document vision processing limits");
        }
        this.visionEnabled = visionEnabled;
        this.visionMaxPages = visionMaxPages;
        this.visionDpi = visionDpi;
        this.visionMaxImageDimension = visionMaxImageDimension;
        this.visionMaxImageBytes = visionMaxImageBytes;
        this.visionSlotWaitSeconds = visionSlotWaitSeconds;
        this.visionSemaphore = new Semaphore(visionConcurrency, true);
        if (maxSegments < 1 || maxImagePixels < 1) {
            throw new IllegalArgumentException("Invalid document extraction limits");
        }
        this.maxSegments = maxSegments;
        this.maxImagePixels = maxImagePixels;
    }

    @Async("documentProcessingExecutor")
    public void process(Long documentId) {
        Document document = null;
        DocumentPageBatchWriter pageWriter = null;
        try {
            document = documentRepository.findWithOwnerAndSubjectById(documentId)
                    .orElseThrow(() -> new ResourceNotFoundException("Document not found"));

            document.setProcessingStatus(DocumentProcessingStatus.PROCESSING);
            document.setProcessingError(null);
            documentRepository.save(document);

            try (StoredDocumentFile storedFile =
                    documentStorageService.openForProcessing(document.getStorageKey())) {
                Path file = storedFile.path();
                DocumentPageBatchWriter writer = new DocumentPageBatchWriter(document);
                pageWriter = writer;
                List<String> visualWarnings = new ArrayList<>();
                DocumentFileType fileType = DocumentFileType.fromFileName(document.getFileName());
                if (fileType == null) {
                    throw new IOException("Stored document has an unsupported file type");
                }
                switch (fileType) {
                    case PDF -> visualWarnings.addAll(extractPdfPages(document, file, writer));
                    case DOCX -> officeDocumentExtractor.extractDocx(
                            file, (referenceType, referenceLabel, text) ->
                                    writer.append(referenceType, referenceLabel, "DOCX", text));
                    case PPTX -> officeDocumentExtractor.extractPptx(
                            file, (referenceType, referenceLabel, text) ->
                                    writer.append(referenceType, referenceLabel, "PPTX", text));
                    case XLSX -> officeDocumentExtractor.extractXlsx(
                            file, (referenceType, referenceLabel, text) ->
                                    writer.append(referenceType, referenceLabel, "XLSX", text));
                    case TXT, MARKDOWN -> extractTextFile(file, fileType, writer);
                    case JPEG, PNG -> extractImageFile(file, document, writer, visualWarnings);
                }
                writer.finish();
                if (writer.segmentCount() == 0) {
                    throw new IOException("No readable content was found in the document");
                }
                document.setPageCount(writer.segmentCount());

                document.setProcessingStatus(DocumentProcessingStatus.COMPLETED);
                document.setProcessedAt(LocalDateTime.now());
                document.setProcessingError(summarizeVisualWarnings(visualWarnings));
                documentRepository.save(document);
            }
        } catch (Exception exception) {
            if (pageWriter != null) {
                pageWriter.cleanup(documentId);
            }
            markFailed(documentId, document, exception);
        }
    }

    @Transactional
    public void markFailed(Long documentId, Exception exception) {
        try {
            Document document = documentRepository.findById(documentId).orElse(null);
            markFailed(documentId, document, exception);
        } catch (RuntimeException statusException) {
            logger.error("Could not persist FAILED status for document {}",
                    documentId, statusException);
        }
    }

    private void markFailed(Long documentId, Document document, Exception exception) {
        logger.error("Document processing failed for document {}: {}",
                documentId, safeError(exception), exception);
        if (document == null) {
            return;
        }
        document.setProcessingStatus(DocumentProcessingStatus.FAILED);
        document.setProcessingError(safeError(exception));
        document.setProcessedAt(LocalDateTime.now());
        try {
            documentRepository.save(document);
        } catch (RuntimeException statusException) {
            logger.error("Could not persist FAILED status for document {}",
                    documentId, statusException);
        }
    }

    private void extractTextFile(
            Path file, DocumentFileType fileType, DocumentPageBatchWriter writer) throws Exception {
        String extractionMethod = fileType == DocumentFileType.MARKDOWN ? "MARKDOWN" : "TEXT";
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            char[] buffer = new char[8192];
            StringBuilder segment = new StringBuilder(12_000);
            int sectionNumber = 1;
            int count;
            while ((count = reader.read(buffer)) != -1) {
                segment.append(buffer, 0, count);
                while (segment.length() >= 12_000) {
                    int end = 12_000;
                    if (Character.isHighSurrogate(segment.charAt(end - 1))
                            && (segment.length() == end
                            || Character.isLowSurrogate(segment.charAt(end)))) {
                        end--;
                    }
                    writer.append(
                            "section", Integer.toString(sectionNumber++), extractionMethod,
                            segment.substring(0, end));
                    segment.delete(0, end);
                }
            }
            if (segment.length() > 0) {
                writer.append("section", Integer.toString(sectionNumber), extractionMethod,
                        segment.toString());
            }
        }
    }

    private void extractImageFile(
            Path file,
            Document document,
            DocumentPageBatchWriter writer,
            List<String> visualWarnings) throws Exception {
        BufferedImage image = readBoundedImage(file);
        try {
            String ocrText = ocrPage(image, 1);
            if (!ocrText.isBlank()) {
                writer.append("image", "1", "OCR", "OCR text:\n" + ocrText);
            }
        } catch (Exception ocrException) {
            recordProcessingWarning(
                    visualWarnings, document.getId(), 1,
                    "OCR failed: " + safeError(ocrException), ocrException);
        }

        if (!visionEnabled) {
            return;
        }
        if (!groqChatService.isVisionConfigured()) {
            recordProcessingWarning(
                    visualWarnings, document.getId(), 1,
                    "Groq vision is not configured", null);
            return;
        }
        try {
            String description = describePageWithLimit(encodeVisionImage(image)).trim();
            if (!description.isBlank()
                    && !"NO_VISUAL_CONTENT".equalsIgnoreCase(description)) {
                writer.append("image", "1", "VISION", "Visual description:\n" + description);
            }
        } catch (Exception visionException) {
            recordProcessingWarning(
                    visualWarnings, document.getId(), 1,
                    "Groq visual analysis failed: " + safeError(visionException),
                    visionException);
        }
    }

    private BufferedImage readBoundedImage(Path file) throws IOException {
        try (ImageInputStream imageInput = ImageIO.createImageInputStream(file.toFile())) {
            if (imageInput == null) {
                throw new IOException("Uploaded image could not be opened");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(imageInput);
            if (!readers.hasNext()) {
                throw new IOException("Uploaded image format is not supported");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(imageInput, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                long pixels = Math.multiplyExact((long) width, height);
                if (pixels > maxImagePixels) {
                    throw new IOException("Image dimensions exceed the configured processing limit");
                }
                int largestDimension = Math.max(width, height);
                int subsampling = Math.max(
                        1, (int) Math.ceil((double) largestDimension / visionMaxImageDimension));
                ImageReadParam readParam = reader.getDefaultReadParam();
                readParam.setSourceSubsampling(subsampling, subsampling, 0, 0);
                BufferedImage image = reader.read(0, readParam);
                if (image == null) {
                    throw new IOException("Uploaded image could not be decoded");
                }
                return image;
            } catch (ArithmeticException exception) {
                throw new IOException("Image dimensions exceed the configured processing limit", exception);
            } finally {
                reader.dispose();
            }
        }
    }

    private final class DocumentPageBatchWriter {
        private static final int MAX_SEGMENT_CHARS = 12_000;
        private static final int BATCH_SIZE = 16;

        private final Document document;
        private final List<DocumentPage> batch = new ArrayList<>(BATCH_SIZE);
        private final StringBuilder content = new StringBuilder(MAX_SEGMENT_CHARS);
        private String referenceType;
        private String referenceLabel;
        private String extractionMethod;
        private int segmentCount;
        private boolean replacementStarted;

        private DocumentPageBatchWriter(Document document) {
            this.document = document;
        }

        private void append(
                String newReferenceType,
                String newReferenceLabel,
                String newExtractionMethod,
                String text) throws Exception {
            if (text == null || text.isBlank()) {
                return;
            }
            if (content.length() > 0
                    && (!referenceType.equals(newReferenceType)
                    || !referenceLabel.equals(newReferenceLabel)
                    || !extractionMethod.equals(newExtractionMethod))) {
                flushContent();
            }
            setReference(newReferenceType, newReferenceLabel, newExtractionMethod);
            int offset = 0;
            if (content.length() > 0 && content.charAt(content.length() - 1) != '\n') {
                if (content.length() == MAX_SEGMENT_CHARS) {
                    flushContent();
                    setReference(newReferenceType, newReferenceLabel, newExtractionMethod);
                } else {
                    content.append('\n');
                }
            }
            while (offset < text.length()) {
                int available = MAX_SEGMENT_CHARS - content.length();
                if (available == 0) {
                    flushContent();
                    setReference(newReferenceType, newReferenceLabel, newExtractionMethod);
                    available = MAX_SEGMENT_CHARS;
                }
                int end = Math.min(text.length(), offset + available);
                if (end < text.length()
                        && Character.isHighSurrogate(text.charAt(end - 1))
                        && Character.isLowSurrogate(text.charAt(end))) {
                    if (end - offset == 1) {
                        flushContent();
                        setReference(newReferenceType, newReferenceLabel, newExtractionMethod);
                        continue;
                    }
                    end--;
                }
                content.append(text, offset, end);
                offset = end;
                if (offset < text.length()) {
                    flushContent();
                    setReference(newReferenceType, newReferenceLabel, newExtractionMethod);
                }
            }
        }

        private void setReference(String type, String label, String method) {
            if (content.length() == 0) {
                referenceType = type;
                referenceLabel = label;
                extractionMethod = method;
            }
        }

        private void flushContent() throws Exception {
            if (content.length() == 0) {
                return;
            }
            if (++segmentCount > maxSegments) {
                throw new IOException("Document exceeds the configured processing segment limit");
            }
            DocumentPage page = new DocumentPage();
            page.setDocument(document);
            page.setPageNumber(segmentCount);
            page.setReferenceType(referenceType);
            page.setReferenceLabel(referenceLabel);
            page.setExtractionMethod(extractionMethod);
            page.setText(content.toString().trim());
            batch.add(page);
            content.setLength(0);
            if (batch.size() >= BATCH_SIZE) {
                flushBatch();
            }
        }

        private void flushBatch() throws Exception {
            if (batch.isEmpty()) {
                return;
            }
            if (!replacementStarted) {
                qdrantVectorStoreService.beginDocumentReplacement(document.getId());
                documentPageRepository.deleteAllByDocumentId(document.getId());
                replacementStarted = true;
            }
            List<DocumentPage> savedPages = documentPageRepository.saveAll(batch);
            qdrantVectorStoreService.indexDocumentPages(
                    document, savedPages, embeddingService, documentRepository);
            batch.clear();
        }

        private void finish() throws Exception {
            flushContent();
            flushBatch();
        }

        private int segmentCount() {
            return segmentCount;
        }

        private void cleanup(Long documentId) {
            if (!replacementStarted) {
                return;
            }
            try {
                qdrantVectorStoreService.deleteDocument(documentId);
            } catch (RuntimeException exception) {
                logger.error("Could not remove partial vectors for failed document {}",
                        documentId, exception);
            }
            try {
                documentPageRepository.deleteAllByDocumentId(documentId);
            } catch (RuntimeException exception) {
                logger.error("Could not remove partial extracted pages for failed document {}",
                        documentId, exception);
            }
        }
    }

    private List<String> extractPdfPages(
            Document document, Path pdf, DocumentPageBatchWriter writer) throws Exception {
        List<String> visualWarnings = new ArrayList<>();
        PDDocument loadedDocument;
        try {
            loadedDocument = Loader.loadPDF(pdf.toFile());
        } catch (Exception pdfException) {
            if (visionEnabled) {
                recordProcessingWarning(
                        visualWarnings, document.getId(), 1,
                        "PDFBox could not open the file; visual analysis was unavailable",
                        pdfException);
            }
            String tikaText;
            try {
                tikaText = extractWithTika(pdf);
            } catch (Exception tikaException) {
                pdfException.addSuppressed(tikaException);
                throw pdfException;
            }
            if (tikaText.isBlank()) {
                throw pdfException;
            }
            writer.append("page", "1", "TIKA", tikaText);
            return visualWarnings;
        }

        try (PDDocument pdDocument = loadedDocument) {
            int pageCount = pdDocument.getNumberOfPages();
            if (pageCount > maxPages) {
                throw new IOException("PDF exceeds the " + maxPages + "-page processing limit");
            }

            PDFRenderer renderer = new PDFRenderer(pdDocument);
            PDFTextStripper stripper = new PDFTextStripper();
            for (int pageIndex = 0; pageIndex < pageCount; pageIndex++) {
                int pageNumber = pageIndex + 1;
                stripper.setStartPage(pageIndex + 1);
                stripper.setEndPage(pageIndex + 1);
                String text = stripper.getText(pdDocument).trim();
                String method = "PDF";
                boolean needsOcr = text.length() < 100;
                boolean visionRequested = visionEnabled && pageIndex < visionMaxPages;
                boolean visionAvailable = visionRequested && groqChatService.isVisionConfigured();
                BufferedImage renderedPage = null;

                if (needsOcr || visionAvailable) {
                    try {
                        if (visionAvailable) {
                            renderedPage = renderBoundedPage(
                                    renderer,
                                    pdDocument.getPage(pageIndex),
                                    pageIndex,
                                    Math.max(ocrDpi, visionDpi));
                        } else {
                            renderedPage = renderBoundedPage(
                                    renderer, pdDocument.getPage(pageIndex), pageIndex, ocrDpi);
                        }
                    } catch (Exception renderException) {
                        if (visionAvailable) {
                            recordProcessingWarning(
                                    visualWarnings, document.getId(), pageNumber,
                                    "page rendering failed", renderException);
                        }
                        if (needsOcr) {
                            logger.warn("Could not render document {} page {} for OCR",
                                    document.getId(), pageNumber, renderException);
                        }
                    }
                }

                if (needsOcr && renderedPage != null) {
                    try {
                        String ocrText = ocrPage(renderedPage, pageNumber);
                        if (!ocrText.isBlank()) {
                            if (text.isBlank()) {
                                text = ocrText;
                                method = "OCR";
                            } else if (!text.equals(ocrText)) {
                                text += "\n\nOCR text: " + ocrText;
                                method = "PDF+OCR";
                            }
                        }
                    } catch (Exception ocrException) {
                        recordProcessingWarning(
                                visualWarnings, document.getId(), pageNumber,
                                "OCR failed: " + safeError(ocrException), ocrException);
                    }
                }

                if (visionRequested && !visionAvailable) {
                    recordProcessingWarning(
                            visualWarnings, document.getId(), pageNumber,
                            "Groq vision is not configured", null);
                } else if (visionAvailable && renderedPage != null) {
                    try {
                        byte[] imageBytes = encodeVisionImage(renderedPage);
                        String description = describePageWithLimit(imageBytes).trim();
                        if (!description.isBlank()
                                && !"NO_VISUAL_CONTENT".equalsIgnoreCase(description)) {
                            text = text.isBlank()
                                    ? "Visual description: " + description
                                    : text + "\n\nVisual description: " + description;
                            method += "+VISION";
                        }
                    } catch (Exception visionException) {
                        recordProcessingWarning(
                                visualWarnings, document.getId(), pageNumber,
                                "Groq visual analysis failed: " + safeError(visionException),
                                visionException);
                    }
                }

                if (!text.isBlank()) {
                    writer.append("page", Integer.toString(pageNumber), method, text);
                }
            }

            if (visionEnabled && pageCount > visionMaxPages) {
                int skippedPages = pageCount - visionMaxPages;
                String warning = "Visual page limit reached; " + skippedPages
                        + " page(s) starting at page " + (visionMaxPages + 1) + " were skipped.";
                logger.warn("Visual analysis page limit reached for document {} starting at page {} "
                                + "({} pages skipped)",
                        document.getId(), visionMaxPages + 1, skippedPages);
                visualWarnings.add(warning);
            }
        }
        return visualWarnings;
    }

    private BufferedImage renderBoundedPage(
            PDFRenderer renderer, PDPage page, int pageIndex, int requestedDpi) throws IOException {
        double pageDimensionPoints = Math.max(
                page.getCropBox().getWidth(), page.getCropBox().getHeight());
        int dimensionLimitedDpi = requestedDpi;
        if (pageDimensionPoints > 0) {
            dimensionLimitedDpi = (int) Math.max(1,
                    Math.min(requestedDpi,
                            Math.floor(visionMaxImageDimension * 72.0 / pageDimensionPoints)));
        }

        BufferedImage rendered = renderer.renderImageWithDPI(pageIndex, dimensionLimitedDpi);
        return resizeToMaxDimension(rendered, visionMaxImageDimension);
    }

    private BufferedImage resizeToMaxDimension(BufferedImage source, int maxDimension) {
        int largestDimension = Math.max(source.getWidth(), source.getHeight());
        if (largestDimension <= maxDimension) {
            return source;
        }
        double scale = (double) maxDimension / largestDimension;
        int width = Math.max(1, (int) Math.floor(source.getWidth() * scale));
        int height = Math.max(1, (int) Math.floor(source.getHeight() * scale));
        return scaleImage(source, width, height);
    }

    private BufferedImage scaleImage(BufferedImage source, int width, int height) {
        BufferedImage scaled = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = scaled.createGraphics();
        try {
            graphics.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return scaled;
    }

    private byte[] encodeVisionImage(BufferedImage image) throws IOException {
        BufferedImage current = image;
        while (true) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            if (!ImageIO.write(current, "jpeg", output)) {
                throw new IOException("No JPEG encoder is available");
            }
            byte[] encoded = output.toByteArray();
            if (encoded.length <= visionMaxImageBytes) {
                return encoded;
            }

            int largestDimension = Math.max(current.getWidth(), current.getHeight());
            if (largestDimension <= 256) {
                throw new IOException("Rendered page image exceeds the configured byte limit");
            }
            double scale = 0.75;
            current = scaleImage(
                    current,
                    Math.max(1, (int) (current.getWidth() * scale)),
                    Math.max(1, (int) (current.getHeight() * scale)));
        }
    }

    private String describePageWithLimit(byte[] imageBytes) throws Exception {
        boolean acquired = false;
        try {
            if (!visionSemaphore.tryAcquire(visionSlotWaitSeconds, TimeUnit.SECONDS)) {
                throw new IOException("Timed out waiting for an available Groq vision slot");
            }
            acquired = true;
            return groqChatService.describeDocumentPage(imageBytes);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw exception;
        } finally {
            if (acquired) {
                visionSemaphore.release();
            }
        }
    }

    private void recordProcessingWarning(
            List<String> warnings,
            Long documentId,
            int pageNumber,
            String message,
            Exception exception) {
        if (exception == null) {
            logger.warn("Document processing issue for document {} page {}: {}",
                    documentId, pageNumber, message);
        } else {
            logger.warn("Document processing issue for document {} page {}: {}",
                    documentId, pageNumber, message, exception);
        }
        if (warnings.size() < 50) {
            warnings.add("Page " + pageNumber + ": " + message);
        }
    }

    private String summarizeVisualWarnings(List<String> warnings) {
        if (warnings.isEmpty()) {
            return null;
        }
        String summary = String.join("; ", warnings);
        return summary.length() > 2000 ? summary.substring(0, 2000) : summary;
    }

    private String extractWithTika(Path pdf) throws Exception {
        return new Tika().parseToString(pdf.toFile()).trim();
    }

    private String ocrPage(BufferedImage image, int pageNumber) throws Exception {
        return switch (ocrProvider) {
            case "disabled" -> "";
            case "groq" -> groqChatService.extractDocumentText(encodeVisionImage(image));
            case "tesseract" -> runTesseract(image, pageNumber);
            default -> throw new IllegalStateException("Unsupported OCR provider");
        };
    }

    private String runTesseract(BufferedImage image, int pageNumber) throws Exception {
        Path tempDir = Files.createTempDirectory("campusgpt-ocr-");
        Path imagePath = tempDir.resolve("page-" + pageNumber + ".png");
        Path outputPath = tempDir.resolve("page-" + pageNumber);
        try {
            if (!ImageIO.write(image, "png", imagePath.toFile())) {
                throw new IOException("No PNG encoder is available");
            }
            ProcessBuilder builder = new ProcessBuilder(
                    tesseractExecutable,
                    imagePath.toAbsolutePath().toString(),
                    outputPath.toAbsolutePath().toString(),
                    "-l",
                    tesseractLanguages);
            builder.redirectErrorStream(true);
            builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            Process process = builder.start();
            try {
                if (!process.waitFor(60, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    process.waitFor(5, TimeUnit.SECONDS);
                    throw new IOException("Tesseract OCR timed out");
                }
                if (process.exitValue() != 0) {
                    throw new IOException("Tesseract OCR exited with status " + process.exitValue());
                }
            } catch (InterruptedException exception) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
                throw exception;
            }
            Path textFile = Path.of(outputPath.toAbsolutePath() + ".txt");
            if (Files.isRegularFile(textFile)) {
                return Files.readString(textFile).trim();
            }
            throw new IOException("Tesseract OCR did not produce a text file");
        } finally {
            deleteTempDirectory(tempDir);
        }
    }

    private void deleteTempDirectory(Path directory) {
        try (var stream = Files.walk(directory)) {
            for (Path path : stream.sorted((left, right) -> right.compareTo(left)).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException exception) {
            logger.warn("Could not remove OCR temporary directory {}", directory, exception);
        }
    }

    private String safeError(Exception exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            message = exception.getClass().getSimpleName();
        }
        return message.length() > 2000 ? message.substring(0, 2000) : message;
    }
}
