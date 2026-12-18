package in.amracare.pharmacy;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.pharmacy.PurchaseDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-035 suppliers, purchase orders and goods receipts. Purchases checks the permissions. */
@RestController
@Tag(name = "purchases", description = "Suppliers, purchase orders, goods receipt (GRN) and labels")
@RequestMapping(value = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
class PurchaseController {
    private final Purchases purchases;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    PurchaseController(Purchases purchases, CurrentUserProvider users, WorkingBranch branch) { this.purchases = purchases; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/suppliers")
    @Operation(operationId = "listSuppliers", summary = "Suppliers, by name")
    List<Supplier> suppliers(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "false") boolean includeInactive) {
        CurrentUser u = user(); return purchases.suppliers(u, branch.current(u), q, includeInactive);
    }

    @PostMapping(value = "/suppliers", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addSupplier", summary = "Add a supplier (STOCK_ADJUST or DRUG_MANAGE)")
    ResponseEntity<Supplier> addSupplier(@Valid @RequestBody SupplierInput in) { CurrentUser u = user(); return ResponseEntity.status(201).body(purchases.addSupplier(u, branch.current(u), in)); }

    @PutMapping(value = "/suppliers/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "updateSupplier", summary = "Change or switch off a supplier (send the version you read)")
    Supplier updateSupplier(@PathVariable UUID id, @Valid @RequestBody SupplierInput in) { CurrentUser u = user(); return purchases.updateSupplier(u, branch.current(u), id, in); }

    @GetMapping("/purchase-orders")
    @Operation(operationId = "listPurchaseOrders", summary = "Purchase orders of the working branch, newest first")
    List<Order> orders(@RequestParam(defaultValue = "false") boolean openOnly) { CurrentUser u = user(); return purchases.orders(u, branch.current(u), openOnly); }

    @GetMapping("/purchase-orders/{id}")
    @Operation(operationId = "getPurchaseOrder", summary = "One purchase order with what has been received")
    Order order(@PathVariable UUID id) { CurrentUser u = user(); return purchases.getOrder(u, branch.current(u), id); }

    @PostMapping(value = "/purchase-orders", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "placePurchaseOrder", summary = "Place a purchase order (STOCK_ADJUST)")
    ResponseEntity<Order> placeOrder(@Valid @RequestBody OrderInput in) { CurrentUser u = user(); return ResponseEntity.status(201).body(purchases.placeOrder(u, branch.current(u), in)); }

    @PostMapping(value = "/purchase-orders/{id}/cancel", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "cancelPurchaseOrder", summary = "Cancel an order with nothing received (STOCK_ADJUST)")
    Order cancel(@PathVariable UUID id, @Valid @RequestBody CancelOrder in) { CurrentUser u = user(); return purchases.cancelOrder(u, branch.current(u), id, in); }

    @GetMapping("/grns")
    @Operation(operationId = "listGrns", summary = "Recent goods receipts of the working branch")
    List<Grn> grns() { CurrentUser u = user(); return purchases.grns(u, branch.current(u)); }

    @GetMapping("/grns/{id}")
    @Operation(operationId = "getGrn", summary = "One goods receipt")
    Grn grn(@PathVariable UUID id) { CurrentUser u = user(); return purchases.getGrn(u, branch.current(u), id); }

    @PostMapping(value = "/grns", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "receiveGoods", summary = "Receive a supplier's invoice into stock: batches, free goods, average cost (STOCK_ADJUST)")
    ResponseEntity<Grn> receive(@Valid @RequestBody GrnInput in) { CurrentUser u = user(); return ResponseEntity.status(201).body(purchases.receive(u, branch.current(u), in)); }

    @GetMapping(value = "/grns/{id}/labels", produces = MediaType.TEXT_HTML_VALUE)
    @Operation(operationId = "grnLabels", summary = "Our own labels for every pack received: item, batch, expiry, MRP (EC-31), as a page to print")
    ResponseEntity<String> labels(@PathVariable UUID id) {
        CurrentUser u = user();
        return ResponseEntity.ok().contentType(new MediaType("text", "html", java.nio.charset.StandardCharsets.UTF_8))
            .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'")
            .body(purchases.labels(u, branch.current(u), id));
    }

    @GetMapping("/stock-items/{id}/cost")
    @Operation(operationId = "getItemCost", summary = "The item's average cost of one unit at the working branch (EC-26)")
    ItemCost cost(@PathVariable UUID id) { CurrentUser u = user(); return purchases.cost(u, branch.current(u), id); }
}
