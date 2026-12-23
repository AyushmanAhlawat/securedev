package com.securedev.backend.access;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Stores a permission as its key ("members.invite"); an unknown key fails loudly. */
@Converter
public class PermissionConverter implements AttributeConverter<Permission, String> {

    @Override
    public String convertToDatabaseColumn(Permission permission) {
        return permission == null ? null : permission.key();
    }

    @Override
    public Permission convertToEntityAttribute(String key) {
        return key == null ? null : Permission.fromKey(key)
                .orElseThrow(() -> new IllegalStateException("Unknown permission in a custom role"));
    }
}
