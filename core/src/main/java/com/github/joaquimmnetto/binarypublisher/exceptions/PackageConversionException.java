package com.github.joaquimmnetto.binarypublisher.exceptions;

public class PackageConversionException extends RuntimeException {

    public final String packageName;

    public PackageConversionException(String packageName, String message) {
        super(message);
        this.packageName = packageName;
    }

    public PackageConversionException(String packageName, Throwable cause) {
        super(cause.getMessage(), cause);
        this.packageName = packageName;
    }

    public String getPackageName() {
        return packageName;
    }
}
