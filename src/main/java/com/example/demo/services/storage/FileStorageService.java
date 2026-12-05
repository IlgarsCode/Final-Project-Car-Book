package com.example.demo.services.storage;

import org.springframework.web.multipart.MultipartFile;

public interface FileStorageService {
    String storeCarImage(MultipartFile file);
    String storeBlogImage(MultipartFile file);

    String storeUserAvatar(MultipartFile file);
    String storeBannerImage(MultipartFile file);
    String storeAboutImage(MultipartFile file);

    void deleteIfExists(String relativePath);
}
