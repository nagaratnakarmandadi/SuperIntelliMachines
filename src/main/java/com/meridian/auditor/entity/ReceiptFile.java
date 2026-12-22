package com.meridian.auditor.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "receipt_files")
@Getter
@Setter
@NoArgsConstructor
public class ReceiptFile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "claim_id", nullable = false)
    private ExpenseClaim claim;

    @Column(nullable = false)
    private String originalFilename;

    private String storedFilename;
    private String contentType;

    @Column(length = 64)
    private String sha256Hash;

    private String detectedLanguage;

    @Column(nullable = false)
    private boolean offlineFallback = false;

    @Column(columnDefinition = "TEXT")
    private String extractionWarning;

    @Column(columnDefinition = "TEXT")
    private String rawAiJson;
}
