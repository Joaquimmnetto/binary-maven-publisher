package com.github.joaquimmnetto.binarypublisher.exceptions


class PackageConversionException extends RuntimeException {
    final String packageName

    PackageConversionException(String packageName, String message) {
        super(message)
        this.packageName = packageName
    }

    PackageConversionException(String packageName, Exception cause) {
        super(cause.message, cause)
        this.packageName = packageName
    }
}
