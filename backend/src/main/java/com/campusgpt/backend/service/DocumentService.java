package com.campusgpt.backend.service;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.Iterator;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.core.io.Resource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import com.campusgpt.backend.dto.DocumentResponse;
import com.campusgpt.backend.entity.Document;
import com.campusgpt.backend.entity.Subject;
import com.campusgpt.backend.entity.User;
import com.campusgpt.backend.exception.ResourceNotFoundException;
import com.campusgpt.backend.repository.DocumentRepository;
import com.campusgpt.backend.repository.SubjectRepository;
import com.campusgpt.backend.repository.UserRepository;

@Service
public class DocumentService {

    private final DocumentRepository documentRepository;
    private final UserRepository userRepository;
    private final SubjectRepository subjectRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final QdrantVectorStoreService qdrantVectorStoreService;
    private final DocumentStorageService documentStorageService;
    private final long maxFileSize;
    private final long maxArchiveExpandedSize;
    private final int maxArchiveEntryCount;
    private final long maxArchiveEntrySize;
    private final double maxArchiveInflateRatio;
    private final long maxImagePixels;
    private final int maxImageDimension;

    public DocumentService(
            DocumentRepository documentRepository,
            UserRepository userRepository,
            SubjectRepository subjectRepository,
            ApplicationEventPublisher eventPublisher,
            QdrantVectorStoreService qdrantVectorStoreService,
            DocumentStorageService documentStorageService,
            @Value("${app.documents.max-file-size:200MB}") DataSize maxFileSize,
            @Value("${app.documents.max-archive-expanded-size:1GB}") DataSize maxArchiveExpandedSize,
            @Value("${app.documents.max-archive-entry-count:10000}") int maxArchiveEntryCount,
            @Value("${app.documents.max-archive-entry-size:128MB}") DataSize maxArchiveEntrySize,
            @Value("${app.documents.max-archive-inflate-ratio:100}") double maxArchiveInflateRatio,
            @Value("${app.document-processing.max-image-pixels:100000000}") long maxImagePixels,
            @Value("${app.document-processing.vision-max-image-dimension:2048}") int maxImageDimension) {
        this.documentRepository = documentRepository;
        this.userRepository = userRepository;
        this.subjectRepository = subjectRepository;
        this.eventPublisher = eventPublisher;
        this.qdrantVectorStoreService = qdrantVectorStoreService;
        this.documentStorageService = documentStorageService;
        this.maxFileSize = maxFileSize.toBytes();
        this.maxArchiveExpandedSize = maxArchiveExpandedSize.toBytes();
        this.maxArchiveEntryCount = maxArchiveEntryCount;
        this.maxArchiveEntrySize = maxArchiveEntrySize.toBytes();
        this.maxArchiveInflateRatio = maxArchiveInflateRatio;
        this.maxImagePixels = maxImagePixels;
        this.maxImageDimension = maxImageDimension;
        if (this.maxFileSize < 1 || this.maxArchiveExpandedSize < 1
                || this.maxArchiveEntryCount < 1 || this.maxArchiveEntrySize < 1
                || !Double.isFinite(this.maxArchiveInflateRatio)
                || this.maxArchiveInflateRatio < 1 || this.maxImagePixels < 1
                || this.maxImageDimension < 256) {
            throw new IllegalArgumentException("Invalid document upload safety limits");
        }
    }

    @Transactional(rollbackFor = IOException.class)
    public DocumentResponse upload(String email, Long subjectId, MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A non-empty document file is required");
        }
        if (file.getSize() > maxFileSize) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
                    "Document exceeds the configured file size limit");
        }
        String originalName = safeFileName(file.getOriginalFilename());
        DocumentFileType fileType = DocumentFileType.fromFileName(originalName);
        if (fileType == null) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "Unsupported document format");
        }

        User owner = findUser(email);
        Subject subject = subjectRepository.findByIdAndOwner_Id(subjectId, owner.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Subject not found"));

        String storageKey = UUID.randomUUID().toString();
        Path stagedFile = Files.createTempFile("campusgpt-upload-", ".tmp");
        boolean storageWriteAttempted = false;
        try {
            try (InputStream input = file.getInputStream()) {
                Files.copy(input, stagedFile, StandardCopyOption.REPLACE_EXISTING);
            }
            validateFile(stagedFile, fileType);
            storageWriteAttempted = true;
            documentStorageService.store(storageKey, stagedFile);
        } catch (IOException | RuntimeException exception) {
            if (storageWriteAttempted) {
                deleteStoredObject(storageKey, exception);
            }
            try {
                Files.deleteIfExists(stagedFile);
            } catch (IOException cleanupException) {
                exception.addSuppressed(cleanupException);
            }
            throw exception;
        }
        try {
            Files.deleteIfExists(stagedFile);
        } catch (IOException exception) {
            deleteStoredObject(storageKey, exception);
            throw exception;
        }

        Document document = new Document();
        document.setOwner(owner);
        document.setSubject(subject);
        document.setFileName(originalName);
        document.setStorageKey(storageKey);
        document.setContentType(fileType.contentType());
        document.setSizeBytes(file.getSize());
        try {
            Document saved = documentRepository.save(document);
            eventPublisher.publishEvent(new DocumentUploadedEvent(saved.getId()));
            return toResponse(saved);
        } catch (RuntimeException exception) {
            deleteStoredObject(storageKey, exception);
            throw exception;
        }
    }

    @Transactional(readOnly = true)
    public List<DocumentResponse> list(String email) {
        Long ownerId = findUser(email).getId();
        return documentRepository.findAllByOwner_IdOrderByUploadedAtDesc(ownerId)
                .stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public List<DocumentResponse> list(String email, Long subjectId) {
        Long ownerId = findUser(email).getId();
        if (subjectId == null) {
            return documentRepository.findAllByOwner_IdOrderByUploadedAtDesc(ownerId)
                    .stream().map(this::toResponse).toList();
        }

        subjectRepository.findByIdAndOwner_Id(subjectId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("Subject not found"));
        return documentRepository
                .findAllByOwner_IdAndSubject_IdOrderByUploadedAtDesc(ownerId, subjectId)
                .stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public DocumentResponse get(String email, Long id) {
        return toResponse(findDocument(email, id));
    }

    @Transactional(readOnly = true)
    public Resource download(String email, Long id) {
        Document document = findDocument(email, id);
        try {
            return documentStorageService.getResource(document.getStorageKey());
        } catch (IOException exception) {
            throw new IllegalStateException("Document file could not be downloaded", exception);
        }
    }

    @Transactional
    public void delete(String email, Long id) throws IOException {
        Document document = findDocument(email, id);
        qdrantVectorStoreService.deleteDocument(document.getId());
        documentStorageService.delete(document.getStorageKey());
        documentRepository.delete(document);
    }

    private void validateFile(Path file, DocumentFileType fileType) throws IOException {
        if (Files.size(file) > maxFileSize) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
                    "Document exceeds the configured file size limit");
        }
        switch (fileType) {
            case PDF -> validatePdf(file);
            case DOCX, PPTX, XLSX -> validateOfficeArchive(file, fileType);
            case TXT, MARKDOWN -> validateText(file);
            case JPEG, PNG -> validateImage(file, fileType);
        }
    }

    private void validatePdf(Path file) throws IOException {
        try (InputStream input = Files.newInputStream(file)) {
            byte[] signature = input.readNBytes(5);
            if (signature.length != 5 || signature[0] != '%'
                    || signature[1] != 'P' || signature[2] != 'D'
                    || signature[3] != 'F' || signature[4] != '-') {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File is not a valid PDF");
            }
        }
        try (PDDocument document = Loader.loadPDF(file.toFile())) {
            if (document.getNumberOfPages() < 1) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "PDF must contain at least one page");
            }
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "PDF content is malformed", exception);
        }
    }

    private void validateText(Path file) throws IOException {
        var decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try (Reader reader = new InputStreamReader(Files.newInputStream(file), decoder)) {
            char[] buffer = new char[8192];
            int count;
            while ((count = reader.read(buffer)) != -1) {
                for (int index = 0; index < count; index++) {
                    if (buffer[index] == '\0') {
                        throw new ResponseStatusException(
                                HttpStatus.BAD_REQUEST, "Text document contains binary data");
                    }
                }
            }
        } catch (java.nio.charset.CharacterCodingException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Text document is not valid UTF-8", exception);
        }
    }

    private void validateImage(Path file, DocumentFileType fileType) throws IOException {
        try {
            try (ImageInputStream imageInput = ImageIO.createImageInputStream(file.toFile())) {
                if (imageInput == null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File is not a valid image");
                }
                Iterator<ImageReader> readers = ImageIO.getImageReaders(imageInput);
                if (!readers.hasNext()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File is not a valid image");
                }
                ImageReader reader = readers.next();
                try {
                    reader.setInput(imageInput, true, true);
                    String detectedFormat = reader.getFormatName();
                    boolean expectedFormat = fileType == DocumentFileType.JPEG
                            ? "jpeg".equalsIgnoreCase(detectedFormat) || "jpg".equalsIgnoreCase(detectedFormat)
                            : "png".equalsIgnoreCase(detectedFormat);
                    if (!expectedFormat) {
                        throw new ResponseStatusException(
                                HttpStatus.BAD_REQUEST, "Image content does not match its file extension");
                    }
                    long pixels = Math.multiplyExact((long) reader.getWidth(0), reader.getHeight(0));
                    if (pixels > maxImagePixels) {
                        throw new ResponseStatusException(
                                HttpStatus.PAYLOAD_TOO_LARGE, "Image dimensions exceed the configured limit");
                    }
                    int subsampling = Math.max(
                            1, (int) Math.ceil((double) Math.max(reader.getWidth(0), reader.getHeight(0))
                                    / maxImageDimension));
                    ImageReadParam readParam = reader.getDefaultReadParam();
                    readParam.setSourceSubsampling(subsampling, subsampling, 0, 0);
                    BufferedImage decoded = reader.read(0, readParam);
                    if (decoded == null) {
                        throw new ResponseStatusException(
                                HttpStatus.BAD_REQUEST, "Image content is malformed");
                    }
                    decoded.flush();
                } catch (ArithmeticException exception) {
                    throw new ResponseStatusException(
                            HttpStatus.PAYLOAD_TOO_LARGE, "Image dimensions exceed the configured limit", exception);
                } finally {
                    reader.dispose();
                }
            }
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Image content is malformed", exception);
        }
    }

    private void validateOfficeArchive(Path file, DocumentFileType fileType) throws IOException {
        Set<String> requiredEntries = new HashSet<>(Set.of(
                "[Content_Types].xml", switch (fileType) {
                    case DOCX -> "word/document.xml";
                    case PPTX -> "ppt/presentation.xml";
                    case XLSX -> "xl/workbook.xml";
                    default -> throw new IllegalArgumentException("Not an Office format");
                }));
        Set<String> entryNames = new HashSet<>();
        long expandedTotal = 0;
        int entryCount = 0;
        try (ZipFile zip = new ZipFile(file.toFile(), StandardCharsets.UTF_8)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (++entryCount > maxArchiveEntryCount) {
                    throw new ResponseStatusException(
                            HttpStatus.PAYLOAD_TOO_LARGE, "Office archive contains too many entries");
                }
                if (!entryNames.add(name)) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST, "Office archive contains duplicate entries");
                }
                if (name.startsWith("/") || name.contains("\\")
                        || List.of(name.split("/")).contains("..")) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST, "Office archive contains an unsafe entry path");
                }
                if (entry.isDirectory()) {
                    continue;
                }
                if (entry.getSize() < 0 || entry.getCompressedSize() < 0
                        || entry.getSize() > maxArchiveEntrySize) {
                    throw new ResponseStatusException(
                            HttpStatus.PAYLOAD_TOO_LARGE, "Office archive entry exceeds the configured limit");
                }
                requiredEntries.remove(name);
                long entryExpanded = 0;
                try (InputStream input = zip.getInputStream(entry)) {
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        entryExpanded += count;
                        expandedTotal += count;
                        if (entryExpanded > maxArchiveEntrySize
                                || expandedTotal > maxArchiveExpandedSize) {
                            throw new ResponseStatusException(
                                    HttpStatus.PAYLOAD_TOO_LARGE,
                                    "Office archive expands beyond the configured limit");
                        }
                    }
                }
                if (entryExpanded != entry.getSize()
                        || (entryExpanded > 0 && entry.getCompressedSize() == 0)
                        || (entry.getCompressedSize() > 0
                        && (double) entryExpanded / entry.getCompressedSize() > maxArchiveInflateRatio)) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST, "Office archive is malformed or has an unsafe compression ratio");
                }
            }
        } catch (java.util.zip.ZipException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Office document is not a valid OOXML archive", exception);
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Office archive content is malformed", exception);
        }
        if (!requiredEntries.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Office archive does not contain valid document content");
        }
        try {
            OfficeDocumentExtractor.validateCoreXml(file, fileType);
        } catch (IOException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Office document content is malformed", exception);
        }
    }

    private String safeFileName(String name) {
        if (name == null || name.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A file name is required");
        }

        private void deleteStoredObject(String storageKey, Exception failure) {
            try {
                documentStorageService.delete(storageKey);
            } catch (IOException | RuntimeException cleanupException) {
                failure.addSuppressed(cleanupException);
            }
        }
        String normalized = name.replace('\\', '/');
        String safeName = normalized.substring(normalized.lastIndexOf('/') + 1);
        if (safeName.length() > 255 || safeName.chars().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File name is invalid");
        }
        return safeName;
    }

    private User findUser(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
    }

    private Document findDocument(String email, Long id) {
        Long ownerId = findUser(email).getId();
        return documentRepository.findByIdAndOwner_Id(id, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("Document not found"));
    }

    private DocumentResponse toResponse(Document document) {
        return new DocumentResponse(document.getId(), document.getSubject().getId(),
                document.getSubject().getName(), document.getFileName(), document.getContentType(),
                document.getSizeBytes(), document.getUploadedAt(), document.getProcessingStatus(),
                document.getPageCount(), document.getProcessingError(), document.getProcessedAt());
    }
}
