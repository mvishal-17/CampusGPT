package com.campusgpt.backend.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class DocumentProcessingEventListener {

    private static final Logger logger =
            LoggerFactory.getLogger(DocumentProcessingEventListener.class);

    private final DocumentProcessingService documentProcessingService;

    public DocumentProcessingEventListener(
            DocumentProcessingService documentProcessingService) {
        this.documentProcessingService = documentProcessingService;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void processUploadedDocument(DocumentUploadedEvent event) {
        try {
            documentProcessingService.process(event.documentId());
        } catch (RuntimeException exception) {
            logger.error("Could not schedule processing for document {}",
                    event.documentId(), exception);
            documentProcessingService.markFailed(event.documentId(), exception);
        }
    }
}
