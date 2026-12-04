package com.lesconstructionssapete.stempyerpserver.platform.error;

/** A service the request needs is down or busy; nothing was changed, retry later (HTTP 503). */
public class ServiceUnavailableException extends ErpException {

  public ServiceUnavailableException(String code, String message) {
    super(code, message);
  }

  public ServiceUnavailableException(String code, String message, Throwable cause) {
    super(code, message, cause);
  }

  @Override
  public ErrorCategory category() {
    return ErrorCategory.UNAVAILABLE;
  }
}
