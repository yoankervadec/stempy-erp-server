package com.lesconstructionssapete.stempyerpserver.modules.company;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Clock;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyRepository.StoredLogo;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.FindLogoOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.SaveLogoOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The company's logo (docs/ARCHITECTURE.md §29.4, step 6), printed on its
 * PDFs (orchestrator). Read with company.settings.read, set and removed with
 * company.settings.update; only the request's own company, any other id is
 * 404 like the generic routes.
 *
 * A logo is a PNG or a JPEG of at most 500 KB and 4,000 pixels a side. It is
 * checked before it is kept: the declared type must match the file's own
 * signature, its size in pixels is read from its header before anything is
 * decoded (so a small file claiming a huge image is refused cheaply), and it
 * must then decode whole.
 */
public class CompanyLogoService {

  public static final int MAX_BYTES = 500 * 1024;
  public static final int MAX_SIDE = 4_000;
  static final String FIELD = "logo";

  /** A logo as the routes send it. */
  public record Logo(String contentType, byte[] image) {
  }

  /** What a stored logo is, without its bytes. */
  public record Summary(String contentType, int width, int height, int bytes) {
  }

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final FindLogoOperation findLogo;
  private final SaveLogoOperation saveLogo;
  private final Clock clock;

  public CompanyLogoService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, FindLogoOperation findLogo,
      SaveLogoOperation saveLogo, Clock clock) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.findLogo = findLogo;
    this.saveLogo = saveLogo;
    this.clock = clock;
  }

  /** The logo; 404 LOGO_NOT_FOUND without one. */
  public Logo logo(RequestContext rc, long companyId) {
    permissions.require(rc, CompanyModule.SETTINGS + ".read");
    requireOwn(rc, companyId);
    StoredLogo stored = uowFactory.executeReadOnly(uow -> findLogo.execute(uow, companyId))
        .orElseThrow(() -> new ResourceNotFoundException("LOGO_NOT_FOUND", "The company has no logo"));
    return new Logo(stored.contentType(), stored.image());
  }

  /** Sets the logo from an uploaded file and its declared Content-Type. */
  public Summary save(RequestContext rc, long companyId, String declaredType, byte[] image) {
    permissions.require(rc, CompanyModule.SETTINGS + ".update");
    requireOwn(rc, companyId);
    Summary checked = check(declaredType, image);
    uowFactory.execute(uow -> saveLogo.execute(uow, new SaveLogoOperation.Input(companyId, checked.contentType(),
        image, checked.width(), checked.height(), rc.userId(), rc.requestId(), clock.instant())));
    return checked;
  }

  /** Removes the logo; 404 LOGO_NOT_FOUND without one. */
  public void remove(RequestContext rc, long companyId) {
    permissions.require(rc, CompanyModule.SETTINGS + ".update");
    requireOwn(rc, companyId);
    boolean removed = uowFactory.execute(uow -> saveLogo.execute(uow, new SaveLogoOperation.Input(companyId, null,
        null, 0, 0, rc.userId(), rc.requestId(), clock.instant())));
    if (!removed) {
      throw new ResourceNotFoundException("LOGO_NOT_FOUND", "The company has no logo");
    }
  }

  private static void requireOwn(RequestContext rc, long companyId) {
    if (companyId != rc.companyId()) {
      throw new ResourceNotFoundException("NOT_FOUND", "company " + companyId + " not found");
    }
  }

  /**
   * The image's type and size, or 422 on "logo": REQUIRED (empty),
   * IMAGE_TOO_LARGE (params max, in KB), UNSUPPORTED_IMAGE (not a PNG or JPEG, or not what it
   * says), INVALID_IMAGE (doesn't decode, or more than MAX_SIDE pixels a side:
   * params max).
   */
  static Summary check(String declaredType, byte[] image) {
    if (image == null || image.length == 0) {
      throw ValidationFailedException.field(FIELD, "REQUIRED", "send the image as the request body");
    }
    if (image.length > MAX_BYTES) {
      throw ValidationFailedException.field(FIELD, "IMAGE_TOO_LARGE", "must be at most " + MAX_BYTES / 1024 + " KB",
          Map.of("max", MAX_BYTES / 1024));
    }
    String type = declaredType == null ? "" : declaredType.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
    boolean png = type.equals("image/png") && startsWith(image, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A);
    boolean jpeg = (type.equals("image/jpeg") || type.equals("image/jpg")) && startsWith(image, 0xFF, 0xD8, 0xFF);
    if (!png && !jpeg) {
      throw ValidationFailedException.field(FIELD, "UNSUPPORTED_IMAGE",
          "must be a PNG or JPEG image, sent with its Content-Type (image/png, image/jpeg)");
    }
    try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(image))) {
      Iterator<ImageReader> readers = in == null ? null : ImageIO.getImageReaders(in);
      if (readers == null || !readers.hasNext()) {
        throw invalid();
      }
      ImageReader reader = readers.next();
      try {
        reader.setInput(in, true, true);
        int width = reader.getWidth(0);
        int height = reader.getHeight(0);
        if (width < 1 || height < 1 || width > MAX_SIDE || height > MAX_SIDE) {
          throw ValidationFailedException.field(FIELD, "INVALID_IMAGE",
              "must be at most " + MAX_SIDE + " pixels a side, is " + width + " x " + height,
              Map.of("max", MAX_SIDE));
        }
        if (reader.read(0) == null) {
          throw invalid();
        }
        return new Summary(png ? "image/png" : "image/jpeg", width, height, image.length);
      } finally {
        reader.dispose();
      }
    } catch (IOException | RuntimeException e) {
      if (e instanceof ValidationFailedException v) {
        throw v;
      }
      throw invalid();
    }
  }

  private static ValidationFailedException invalid() {
    return ValidationFailedException.field(FIELD, "INVALID_IMAGE", "isn't a readable image",
        Map.of("max", MAX_SIDE));
  }

  private static boolean startsWith(byte[] bytes, int... prefix) {
    if (bytes.length < prefix.length) {
      return false;
    }
    for (int i = 0; i < prefix.length; i++) {
      if ((bytes[i] & 0xFF) != prefix[i]) {
        return false;
      }
    }
    return true;
  }
}
