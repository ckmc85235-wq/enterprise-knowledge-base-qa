package com.kb.module.document.storage;

import com.kb.common.api.ErrorCode;
import com.kb.common.exception.BusinessException;
import io.minio.*;
import io.minio.http.Method;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.util.*;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class FileStorageService {

    private final MinioClient minioClient;
    private final StorageProperties properties;

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            ".pdf", ".doc", ".docx", ".txt", ".md",
            ".ppt", ".pptx", ".xls", ".xlsx", ".csv"
    );

    private static final Map<String, List<byte[]>> MAGIC_NUMBERS = Map.ofEntries(
            Map.entry(".pdf", List.of(new byte[]{0x25, 0x50, 0x44, 0x46})),
            Map.entry(".doc", List.of(
                    new byte[]{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1}
            )),
            Map.entry(".docx", List.of(new byte[]{0x50, 0x4B, 0x03, 0x04})),
            Map.entry(".ppt", List.of(
                    new byte[]{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1}
            )),
            Map.entry(".pptx", List.of(new byte[]{0x50, 0x4B, 0x03, 0x04})),
            Map.entry(".xls", List.of(
                    new byte[]{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1}
            )),
            Map.entry(".xlsx", List.of(new byte[]{0x50, 0x4B, 0x03, 0x04})),
            Map.entry(".zip", List.of(new byte[]{0x50, 0x4B, 0x03, 0x04}))
    );

    private static final long MAX_SIZE = 20 * 1024 * 1024L;

    public FileUploadResult upload(MultipartFile file, Long kbId) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "empty file");
        }
        if (file.getSize() > MAX_SIZE) {
            throw new BusinessException(ErrorCode.FILE_TOO_LARGE, "file max 20MB");
        }

        String originalName = file.getOriginalFilename();
        if (originalName == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "missing filename");
        }
        String ext = extractExtension(originalName);
        if (!ALLOWED_EXTENSIONS.contains(ext.toLowerCase())) {
            throw new BusinessException(ErrorCode.FILE_TYPE_NOT_ALLOWED, "file type not allowed: " + ext);
        }

        try (java.io.InputStream is = file.getInputStream()) {
            byte[] header = is.readNBytes(8);
            validateMagicNumber(ext.toLowerCase(), header);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.FILE_UPLOAD_FAILED, "read file header failed");
        }

        try {
            String fileId = UUID.randomUUID().toString().replace("-", "");
            String objectName = kbId + "/" + fileId + ext;
            ensureBucket();

            minioClient.putObject(PutObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(objectName)
                    .stream(file.getInputStream(), file.getSize(), -1)
                    .contentType(file.getContentType())
                    .build());

            String url = minioClient.getPresignedObjectUrl(
                    GetPresignedObjectUrlArgs.builder()
                            .bucket(properties.getBucket())
                            .object(objectName)
                            .method(Method.GET)
                            .expiry(7, TimeUnit.DAYS)
                            .build());

            log.info("File uploaded: kbId={}, original={}, object={}", kbId, originalName, objectName);
            return new FileUploadResult(fileId, originalName, objectName, url, file.getSize(), ext.toLowerCase());
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("Upload failed", e);
            throw new BusinessException(ErrorCode.FILE_UPLOAD_FAILED, "文件存储服务暂时不可用，请稍后重试");
        }
    }

    public FileUploadResult upload(String fileName, byte[] bytes, Long kbId) {
        return upload(fileName, bytes, kbId, MAX_SIZE);
    }

    public FileUploadResult upload(String fileName, byte[] bytes, Long kbId, long maxBytes) {
        if (bytes == null || bytes.length == 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "empty file");
        }
        if (bytes.length > maxBytes) {
            throw new BusinessException(ErrorCode.FILE_TOO_LARGE, "file max " + (maxBytes / 1024 / 1024) + "MB");
        }
        String ext = extractExtension(fileName);
        if (!ALLOWED_EXTENSIONS.contains(ext.toLowerCase())) {
            throw new BusinessException(ErrorCode.FILE_TYPE_NOT_ALLOWED, "file type not allowed: " + ext);
        }
        try {
            String fileId = UUID.randomUUID().toString().replace("-", "");
            String objectName = kbId + "/" + fileId + ext;
            ensureBucket();
            try (InputStream stream = new java.io.ByteArrayInputStream(bytes)) {
                minioClient.putObject(PutObjectArgs.builder()
                        .bucket(properties.getBucket())
                        .object(objectName)
                        .stream(stream, bytes.length, -1)
                        .contentType("application/octet-stream")
                        .build());
            }
            String url = minioClient.getPresignedObjectUrl(
                    GetPresignedObjectUrlArgs.builder()
                            .bucket(properties.getBucket())
                            .object(objectName)
                            .method(Method.GET)
                            .expiry(7, TimeUnit.DAYS)
                            .build());
            return new FileUploadResult(fileId, fileName, objectName, url, bytes.length, ext.toLowerCase());
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("Upload failed", e);
            throw new BusinessException(ErrorCode.FILE_UPLOAD_FAILED);
        }
    }

    public byte[] download(String objectName) {
        try (InputStream stream = minioClient.getObject(
                GetObjectArgs.builder().bucket(properties.getBucket()).object(objectName).build())) {
            return stream.readAllBytes();
        } catch (Exception e) {
            log.error("Download failed: {}", objectName, e);
            throw new BusinessException("文件存储服务暂时不可用，请稍后重试");
        }
    }

    public void delete(String objectName) {
        try {
            minioClient.removeObject(
                    RemoveObjectArgs.builder().bucket(properties.getBucket()).object(objectName).build());
            log.info("File deleted: {}", objectName);
        } catch (Exception e) {
            log.error("Delete failed: {}", objectName, e);
            throw new BusinessException("file delete failed");
        }
    }

    private void ensureBucket() {
        try {
            boolean exists = minioClient.bucketExists(
                    BucketExistsArgs.builder().bucket(properties.getBucket()).build());
            if (!exists) {
                minioClient.makeBucket(
                        MakeBucketArgs.builder().bucket(properties.getBucket()).build());
            }
        } catch (Exception e) {
            throw new BusinessException("bucket check/create failed: " + e.getMessage());
        }
    }

    private String extractExtension(String filename) {
        int idx = filename.lastIndexOf('.');
        if (idx < 0) {
            return "";
        }
        return filename.substring(idx);
    }

    private void validateMagicNumber(String ext, byte[] header) {
        List<byte[]> expectedList = MAGIC_NUMBERS.get(ext);
        if (expectedList == null || expectedList.isEmpty()) {
            return;
        }
        for (byte[] expected : expectedList) {
            if (header.length < expected.length) {
                continue;
            }
            boolean match = true;
            for (int i = 0; i < expected.length; i++) {
                if (header[i] != expected[i]) {
                    match = false;
                    break;
                }
            }
            if (match) {
                return;
            }
        }
        throw new BusinessException(ErrorCode.FILE_MAGIC_MISMATCH,
                "file magic mismatch, extension does not match file content");
    }

    public record FileUploadResult(
            String fileId,
            String fileName,
            String objectName,
            String url,
            long size,
            String extension
    ) {}
}
