package in.amracare.pharmacy;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-035 suppliers, purchase orders and goods receipts (handbook 9s). Money is rupees as text with two decimals. */
public final class PurchaseDtos {
    private PurchaseDtos() {}

    static final String RUPEES = "[0-9]{1,8}(\\.[0-9]{1,2})?";
    static final String PERCENT = "[0-9]{1,3}(\\.[0-9]{1,2})?";

    public record Supplier(@NotNull UUID id, @NotNull String name, String gstin, String phone, String address, @NotNull Boolean active, @NotNull Integer version) {}

    public record SupplierInput(@NotBlank @Size(max = 120) String name,
                                @Schema(description = "15-character GSTIN, e.g. 27AAAAA0000A1Z5") @Pattern(regexp = "[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]") String gstin,
                                @Pattern(regexp = "[0-9]{10}") String phone, @Size(max = 300) String address, Boolean active, Integer version) {}

    @Schema(name = "PurchaseOrderStatus")
    public enum OrderStatus { ORDERED, PART_RECEIVED, RECEIVED, CANCELLED }

    public record OrderLineInput(@NotNull UUID itemId, @NotNull UUID packId, @NotNull @Min(1) @Max(100_000) Integer qtyPacks,
                                 @Schema(description = "Expected price of one pack before GST") @Pattern(regexp = RUPEES) String rate) {}

    public record OrderInput(@NotNull UUID supplierId, @Size(max = 300) String note, @NotNull @Size(min = 1, max = 100) List<@Valid OrderLineInput> lines) {}

    public record OrderLine(@NotNull UUID id, @NotNull Integer lineNo, @NotNull UUID itemId, @NotNull String itemName, @NotNull UUID packId,
                            @NotNull String packName, @NotNull Integer packUnits, @NotNull Integer qtyPacks, String rate,
                            @NotNull Long orderedUnits, @NotNull Long receivedUnits) {}

    public record Order(@NotNull UUID id, @NotNull String number, @NotNull UUID supplierId, @NotNull String supplierName, @NotNull OrderStatus status,
                        String note, @NotNull Instant orderedAt, @NotNull String orderedName, String cancelReason, @NotNull Integer version,
                        @NotNull List<OrderLine> lines) {}

    public record CancelOrder(@NotBlank @Size(max = 300) String reason, @NotNull Integer version) {}

    public record GrnLineInput(@Schema(description = "The purchase order line this receives, if any") UUID orderLineId,
                               @NotNull UUID itemId, @NotNull UUID packId,
                               @NotNull @Min(0) @Max(100_000) Integer qtyPacks,
                               @Schema(description = "EC-26: free packs, at zero cost") @Min(0) @Max(100_000) Integer freePacks,
                               @Schema(description = "Price of one pack before discount and GST") @NotBlank @Pattern(regexp = RUPEES) String rate,
                               @Pattern(regexp = PERCENT) String discountPct,
                               @NotBlank @Pattern(regexp = PERCENT) String gstRate,
                               @NotBlank @Pattern(regexp = "[0-9A-Za-z/.-]{1,30}") String batchNo,
                               @Schema(description = "Expiry month as printed, e.g. 2028-06") @NotBlank @Pattern(regexp = "20[0-9]{2}-(0[1-9]|1[0-2])") String expiry,
                               @Schema(description = "MRP printed on the pack named by mrpPackId") @NotBlank @Pattern(regexp = RUPEES) String mrp,
                               @NotNull UUID mrpPackId, @Size(max = 80) String manufacturer) {}

    public record GrnInput(@NotNull UUID supplierId, UUID orderId, @NotNull UUID locationId,
                           @NotBlank @Size(max = 40) String invoiceNo, @NotNull LocalDate invoiceDate,
                           @Schema(description = "The invoice's total, GST included; checked against the lines (₹1 round-off allowed)") @Pattern(regexp = RUPEES) String invoiceTotal,
                           @NotNull @Size(min = 1, max = 200) List<@Valid GrnLineInput> lines) {}

    public record GrnLine(@NotNull Integer lineNo, @NotNull UUID itemId, @NotNull String itemName, @NotNull UUID batchId, @NotNull String batchNo,
                          @NotNull String expiryMonth, @NotNull String mrp, @NotNull String mrpPackName, @NotNull String packName,
                          @NotNull Integer qtyPacks, @NotNull Integer freePacks, @NotNull Long units, @NotNull Long freeUnits,
                          @NotNull String rate, @NotNull String discountPct, @NotNull String gstRate, @NotNull String amount,
                          @Schema(description = "Cost of one base unit, free units included, rupees with up to 4 decimals") @NotNull String unitCost) {}

    public record Grn(@NotNull UUID id, @NotNull String number, @NotNull UUID supplierId, @NotNull String supplierName, UUID orderId, String orderNumber,
                      @NotNull UUID locationId, @NotNull String locationName, @NotNull String invoiceNo, @NotNull LocalDate invoiceDate,
                      @NotNull String total, @NotNull Instant receivedAt, @NotNull String receivedName, @NotNull Integer labelCount,
                      @NotNull List<GrnLine> lines) {}

    public record ItemCost(@NotNull UUID itemId, @Schema(description = "Average cost of one base unit at this branch, rupees") String averageUnitCost) {}
}
