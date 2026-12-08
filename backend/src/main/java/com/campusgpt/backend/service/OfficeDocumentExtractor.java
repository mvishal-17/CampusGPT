package com.campusgpt.backend.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.xml.XMLConstants;
import javax.xml.parsers.SAXParserFactory;

import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler;
import org.apache.poi.xssf.model.StylesTable;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

final class OfficeDocumentExtractor {

    private static final Pattern SLIDE_ENTRY = Pattern.compile("ppt/slides/slide(\\d+)\\.xml");

    static void validateCoreXml(Path file, DocumentFileType fileType) throws IOException {
        String contentEntry = switch (fileType) {
            case DOCX -> "word/document.xml";
            case PPTX -> "ppt/presentation.xml";
            case XLSX -> "xl/workbook.xml";
            default -> throw new IllegalArgumentException("Not an Office format");
        };
        try (ZipFile zip = new ZipFile(file.toFile(), StandardCharsets.UTF_8)) {
            parseZipEntry(zip, "[Content_Types].xml", new DefaultHandler());
            parseZipEntry(zip, contentEntry, new DefaultHandler());
        } catch (IOException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IOException("Office document XML is malformed", exception);
        }
    }

    void extractDocx(Path file, SegmentConsumer consumer) throws Exception {
        try (ZipFile zip = new ZipFile(file.toFile(), StandardCharsets.UTF_8)) {
            parseZipEntry(zip, "word/document.xml", new DocxHandler(consumer));
        }
    }

    void extractPptx(Path file, SegmentConsumer consumer) throws Exception {
        try (ZipFile zip = new ZipFile(file.toFile(), StandardCharsets.UTF_8)) {
            Map<String, String> slideTargets = new HashMap<>();
            ZipEntry relationships = zip.getEntry("ppt/_rels/presentation.xml.rels");
            if (relationships != null) {
                try (InputStream input = zip.getInputStream(relationships)) {
                    parseXml(input, new PresentationRelationshipsHandler(slideTargets));
                }
            }

            List<String> orderedRelationships = new ArrayList<>();
            ZipEntry presentation = zip.getEntry("ppt/presentation.xml");
            if (presentation != null) {
                try (InputStream input = zip.getInputStream(presentation)) {
                    parseXml(input, new PresentationOrderHandler(orderedRelationships));
                }
            }

            List<String> slides = new ArrayList<>();
            for (String relationshipId : orderedRelationships) {
                String target = slideTargets.get(relationshipId);
                if (target != null) {
                    slides.add(resolvePackageTarget("ppt", target));
                }
            }
            if (slides.isEmpty()) {
                zip.stream()
                        .map(ZipEntry::getName)
                        .filter(name -> SLIDE_ENTRY.matcher(name).matches())
                        .sorted(Comparator.comparingInt(OfficeDocumentExtractor::slideNumber))
                        .forEach(slides::add);
            }
            if (slides.isEmpty()) {
                throw new IOException("PowerPoint file contains no slides");
            }

            for (int index = 0; index < slides.size(); index++) {
                ZipEntry entry = zip.getEntry(slides.get(index));
                if (entry == null) {
                    throw new IOException("PowerPoint slide XML is missing");
                }
                String slideNumber = Integer.toString(index + 1);
                SlideTextHandler handler = new SlideTextHandler(consumer, slideNumber);
                try (InputStream input = zip.getInputStream(entry)) {
                    parseXml(input, handler);
                }
                handler.finish();
            }
        }
    }

    void extractXlsx(Path file, SegmentConsumer consumer) throws Exception {
        try (OPCPackage packageFile = OPCPackage.open(file.toFile(), PackageAccess.READ)) {
            XSSFReader reader = new XSSFReader(packageFile);
            StylesTable styles = reader.getStylesTable();
            ReadOnlySharedStringsTable sharedStrings =
                    new ReadOnlySharedStringsTable(packageFile);
            XSSFReader.SheetIterator sheets =
                    (XSSFReader.SheetIterator) reader.getSheetsData();
            DataFormatter formatter = new DataFormatter();
            int sheetCount = 0;
            while (sheets.hasNext()) {
                sheetCount++;
                InputStream input = sheets.next();
                String sheetName = sheets.getSheetName();
                try (input) {
                    XMLReader xmlReader = XMLHelper.newXMLReader();
                    xmlReader.setContentHandler(new XSSFSheetXMLHandler(
                            styles,
                            null,
                            sharedStrings,
                            new SpreadsheetRowsHandler(sheetName, consumer),
                            formatter,
                            false));
                    xmlReader.parse(new InputSource(input));
                }
            }
            if (sheetCount == 0) {
                throw new IOException("Excel workbook contains no sheets");
            }
        }
    }

    private static void parseZipEntry(
            ZipFile zip, String entryName, DefaultHandler handler) throws Exception {
        ZipEntry entry = zip.getEntry(entryName);
        if (entry == null) {
            throw new IOException("Office document content is missing");
        }
        try (InputStream input = zip.getInputStream(entry)) {
            parseXml(input, handler);
        }
    }

    private static void parseXml(InputStream input, DefaultHandler handler) throws Exception {
        SAXParserFactory factory = SAXParserFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setXIncludeAware(false);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        XMLReader reader = factory.newSAXParser().getXMLReader();
        reader.setEntityResolver((publicId, systemId) -> new InputSource());
        reader.setContentHandler(handler);
        reader.parse(new InputSource(input));
    }

    private static String resolvePackageTarget(String base, String target) {
        String path = target.startsWith("/") ? target.substring(1) : base + "/" + target;
        List<String> parts = new ArrayList<>();
        for (String part : path.replace('\\', '/').split("/")) {
            if (part.isBlank() || ".".equals(part)) {
                continue;
            }
            if ("..".equals(part)) {
                if (!parts.isEmpty()) {
                    parts.remove(parts.size() - 1);
                }
            } else {
                parts.add(part);
            }
        }
        return String.join("/", parts);
    }

    private static int slideNumber(String entryName) {
        Matcher matcher = SLIDE_ENTRY.matcher(entryName);
        return matcher.matches() ? Integer.parseInt(matcher.group(1)) : Integer.MAX_VALUE;
    }

    private static String localName(String localName, String qualifiedName) {
        if (localName != null && !localName.isEmpty()) {
            return localName;
        }
        int separator = qualifiedName.indexOf(':');
        return separator >= 0 ? qualifiedName.substring(separator + 1) : qualifiedName;
    }

    private static String attribute(Attributes attributes, String name) {
        for (int index = 0; index < attributes.getLength(); index++) {
            if (name.equals(attributes.getLocalName(index))
                    || name.equals(attributes.getQName(index))) {
                return attributes.getValue(index);
            }
        }
        return null;
    }

    @FunctionalInterface
    interface SegmentConsumer {
        void accept(String referenceType, String referenceLabel, String text) throws Exception;
    }

    private static final class DocxHandler extends DefaultHandler {
        private static final int MAX_BLOCK_CHARS = 1_000_000;
        private final SegmentConsumer consumer;
        private final List<String> rowCells = new ArrayList<>();
        private StringBuilder paragraph;
        private StringBuilder cell;
        private String paragraphStyle;
        private boolean capturingText;
        private boolean inTable;
        private boolean firstTableRow;
        private int sectionNumber = 1;
        private boolean emittedSectionContent;
        private int tableRowChars;

        private DocxHandler(SegmentConsumer consumer) {
            this.consumer = consumer;
        }

        @Override
        public void startElement(String uri, String local, String qualified, Attributes attributes)
                throws SAXException {
            String name = localName(local, qualified);
            switch (name) {
                case "tbl" -> {
                    inTable = true;
                    firstTableRow = true;
                }
                case "tr" -> {
                    rowCells.clear();
                    tableRowChars = 0;
                }
                case "tc" -> cell = new StringBuilder();
                case "p" -> {
                    paragraph = new StringBuilder();
                    paragraphStyle = null;
                }
                case "pStyle" -> paragraphStyle = attribute(attributes, "val");
                case "t" -> capturingText = true;
                case "tab" -> {
                    if (paragraph != null) {
                        append(paragraph, "\t");
                    }
                }
                case "br", "cr" -> {
                    if (paragraph != null) {
                        append(paragraph, "\n");
                    }
                }
                default -> {
                }
            }
        }

        @Override
        public void characters(char[] characters, int start, int length) throws SAXException {
            if (capturingText && paragraph != null) {
                if (paragraph.length() + length > MAX_BLOCK_CHARS) {
                    throw new SAXException("Word paragraph exceeds the extraction limit");
                }
                paragraph.append(characters, start, length);
            }
        }

        @Override
        public void endElement(String uri, String local, String qualified) throws SAXException {
            String name = localName(local, qualified);
            try {
                switch (name) {
                    case "t" -> capturingText = false;
                    case "p" -> {
                        String value = paragraph == null ? "" : paragraph.toString().trim();
                        if (!value.isBlank()) {
                            if (cell != null) {
                                int separatorLength = cell.length() == 0 ? 0 : 3;
                                if (cell.length() + separatorLength + value.length()
                                        > MAX_BLOCK_CHARS) {
                                    throw new SAXException(
                                            "Word table cell exceeds the extraction limit");
                                }
                                if (cell.length() > 0) {
                                    cell.append(" / ");
                                }
                                cell.append(value);
                            } else {
                                if (isHeading(paragraphStyle) && emittedSectionContent) {
                                    sectionNumber++;
                                    emittedSectionContent = false;
                                }
                                consumer.accept(
                                        "section",
                                        Integer.toString(sectionNumber),
                                        formatHeading(paragraphStyle, value));
                                emittedSectionContent = true;
                            }
                        }
                        paragraph = null;
                    }
                    case "tc" -> {
                        String value = cell == null ? "" : cell.toString().trim();
                        tableRowChars += value.length();
                        if (rowCells.size() >= 16_384 || tableRowChars > MAX_BLOCK_CHARS) {
                            throw new SAXException("Word table row exceeds the extraction limit");
                        }
                        rowCells.add(value);
                        cell = null;
                    }
                    case "tr" -> emitTableRow();
                    case "tbl" -> {
                        inTable = false;
                        consumer.accept("section", "1", "\n");
                    }
                    default -> {
                    }
                }
            } catch (Exception exception) {
                throw new SAXException(exception);
            }
        }

        private void emitTableRow() throws Exception {
            if (!inTable || rowCells.isEmpty()) {
                return;
            }
            StringBuilder row = new StringBuilder("|");
            for (String value : rowCells) {
                row.append(' ').append(value.replace("|", "\\|")).append(" |");
            }
            String reference = Integer.toString(sectionNumber);
            consumer.accept("section", reference, row.toString());
            emittedSectionContent = true;
            if (firstTableRow) {
                StringBuilder separator = new StringBuilder("|");
                for (int index = 0; index < rowCells.size(); index++) {
                    separator.append(" --- |");
                }
                consumer.accept("section", reference, separator.toString());
                firstTableRow = false;
            }
        }

        private void append(StringBuilder target, String value) throws SAXException {
            if (target.length() + value.length() > MAX_BLOCK_CHARS) {
                throw new SAXException("Word paragraph exceeds the extraction limit");
            }
            target.append(value);
        }

        private String formatHeading(String style, String value) {
            if (style == null) {
                return value;
            }
            String normalized = style.toLowerCase(Locale.ROOT);
            if (normalized.startsWith("heading")) {
                String level = normalized.replaceAll("[^0-9]", "");
                int depth = level.isEmpty() ? 1 : Math.min(6, Integer.parseInt(level));
                return "#".repeat(depth) + " " + value;
            }
            return "title".equals(normalized) ? "# " + value : value;
        }

        private boolean isHeading(String style) {
            if (style == null) {
                return false;
            }
            String normalized = style.toLowerCase(Locale.ROOT);
            return normalized.startsWith("heading") || "title".equals(normalized);
        }
    }

    private static final class PresentationRelationshipsHandler extends DefaultHandler {
        private final Map<String, String> slideTargets;

        private PresentationRelationshipsHandler(Map<String, String> slideTargets) {
            this.slideTargets = slideTargets;
        }

        @Override
        public void startElement(String uri, String local, String qualified, Attributes attributes) {
            if ("Relationship".equals(localName(local, qualified))) {
                String target = attribute(attributes, "Target");
                String type = attribute(attributes, "Type");
                if (target != null && type != null && type.endsWith("/slide")) {
                    slideTargets.put(attribute(attributes, "Id"), target);
                }
            }
        }
    }

    private static final class PresentationOrderHandler extends DefaultHandler {
        private final List<String> relationshipIds;

        private PresentationOrderHandler(List<String> relationshipIds) {
            this.relationshipIds = relationshipIds;
        }

        @Override
        public void startElement(String uri, String local, String qualified, Attributes attributes) {
            if ("sldId".equals(localName(local, qualified))) {
                String relationshipId = attribute(attributes, "id");
                if (relationshipId != null) {
                    relationshipIds.add(relationshipId);
                }
            }
        }
    }

    private static final class SlideTextHandler extends DefaultHandler {
        private static final int MAX_BLOCK_CHARS = 12_000;
        private final SegmentConsumer consumer;
        private final String slideNumber;
        private final StringBuilder text = new StringBuilder(MAX_BLOCK_CHARS);
        private boolean capturingText;

        private SlideTextHandler(SegmentConsumer consumer, String slideNumber) {
            this.consumer = consumer;
            this.slideNumber = slideNumber;
        }

        @Override
        public void startElement(String uri, String local, String qualified, Attributes attributes)
                throws SAXException {
            String name = localName(local, qualified);
            if ("p".equals(name) && text.length() > 0) {
                append("\n");
            } else if ("tc".equals(name)) {
                append(" | ");
            } else if ("t".equals(name)) {
                capturingText = true;
            }
        }

        @Override
        public void characters(char[] characters, int start, int length) throws SAXException {
            if (capturingText) {
                append(new String(characters, start, length));
            }
        }

        @Override
        public void endElement(String uri, String local, String qualified) {
            if ("t".equals(localName(local, qualified))) {
                capturingText = false;
            }
        }

        private void append(String value) throws SAXException {
            int offset = 0;
            while (offset < value.length()) {
                int available = MAX_BLOCK_CHARS - text.length();
                int end = Math.min(value.length(), offset + available);
                if (end < value.length()
                        && Character.isHighSurrogate(value.charAt(end - 1))
                        && Character.isLowSurrogate(value.charAt(end))) {
                    if (end - offset == 1) {
                        emit();
                        continue;
                    }
                    end--;
                }
                text.append(value, offset, end);
                offset = end;
                if (text.length() >= MAX_BLOCK_CHARS) {
                    emit();
                }
            }
        }

        private void emit() throws SAXException {
            String value = text.toString().trim();
            text.setLength(0);
            if (value.isBlank()) {
                return;
            }
            try {
                consumer.accept("slide", slideNumber, value);
            } catch (Exception exception) {
                throw new SAXException(exception);
            }
        }

        private void finish() throws SAXException {
            emit();
        }
    }

    private static final class SpreadsheetRowsHandler
            implements XSSFSheetXMLHandler.SheetContentsHandler {
        private final String sheetName;
        private final SegmentConsumer consumer;
        private final TreeMap<Integer, String> cells = new TreeMap<>();
        private int rowChars;

        private SpreadsheetRowsHandler(String sheetName, SegmentConsumer consumer) {
            this.sheetName = sheetName == null || sheetName.isBlank() ? "Sheet" : sheetName;
            this.consumer = consumer;
        }

        @Override
        public void startRow(int rowNumber) {
            cells.clear();
            rowChars = 0;
        }

        @Override
        public void endRow(int rowNumber) {
            if (cells.isEmpty()) {
                return;
            }
            StringBuilder row = new StringBuilder(
                    rowNumber == 0 ? "Header row (if present): " : "Row " + (rowNumber + 1) + ": ");
            boolean first = true;
            for (Map.Entry<Integer, String> cell : cells.entrySet()) {
                if (!first) {
                    row.append(" | ");
                }
                row.append(columnName(cell.getKey())).append('=').append(cell.getValue());
                first = false;
            }
            try {
                consumer.accept("sheet", sheetName,
                        "Sheet " + sheetName + ", " + row);
            } catch (Exception exception) {
                throw new IllegalStateException("Could not extract spreadsheet row", exception);
            }
        }

        @Override
        public void cell(String cellReference, String formattedValue,
                org.apache.poi.xssf.usermodel.XSSFComment comment) {
            int column = columnIndex(cellReference);
            String value = formattedValue == null ? "" : formattedValue.trim();
            rowChars += value.length();
            if (cells.size() >= 16_384 || rowChars > 1_000_000) {
                throw new IllegalStateException("Spreadsheet row exceeds the extraction limit");
            }
            cells.put(column, value);
        }

        @Override
        public void headerFooter(String text, boolean isHeader, String tagName) {
        }

        private static int columnIndex(String cellReference) {
            if (cellReference == null) {
                return 0;
            }
            int column = 0;
            for (int index = 0; index < cellReference.length(); index++) {
                char character = cellReference.charAt(index);
                if (character < 'A' || character > 'Z') {
                    break;
                }
                column = column * 26 + character - 'A' + 1;
            }
            return Math.max(0, column - 1);
        }

        private static String columnName(int zeroBasedColumn) {
            int column = zeroBasedColumn + 1;
            StringBuilder name = new StringBuilder();
            while (column > 0) {
                int remainder = (column - 1) % 26;
                name.insert(0, (char) ('A' + remainder));
                column = (column - 1) / 26;
            }
            return name.toString();
        }
    }
}
