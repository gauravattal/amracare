package in.amracare.pharmacy;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.pharmacy.StockDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

/** DEV-034 the pharmacy's item master and stock locations. StockItems checks the permissions. */
@RestController
@Tag(name = "stock", description = "Stock items, packs, batches and locations")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class StockController {
    private final StockItems items;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    StockController(StockItems items, CurrentUserProvider users, WorkingBranch branch) { this.items = items; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }
    private UUID here(CurrentUser u) { return branch.current(u); }

    @GetMapping("/api/stock-items")
    @Operation(operationId = "searchStockItems", summary = "Stock items by name")
    List<StockItem> search(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "false") boolean includeInactive,
                           @RequestParam(defaultValue = "30") int limit) { CurrentUser u = user(); return items.search(u, here(u), q, includeInactive, limit); }

    @GetMapping("/api/stock-items/{id}")
    @Operation(operationId = "getStockItem", summary = "A stock item with its packs and batches")
    StockItem get(@PathVariable UUID id) { CurrentUser u = user(); return items.get(u, here(u), id); }

    @GetMapping("/api/stock-items/by-barcode/{barcode}")
    @Operation(operationId = "getStockItemByBarcode", summary = "The item whose pack has this barcode; 404 when none")
    StockItem byBarcode(@PathVariable String barcode) {
        CurrentUser u = user();
        return items.byBarcode(u, here(u), barcode).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @PostMapping(value = "/api/stock-items", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "addStockItem", summary = "Add a stock item with its packs (DRUG_MANAGE)")
    StockItem add(@Valid @RequestBody StockItemInput in) { CurrentUser u = user(); return items.create(u, here(u), in); }

    @PutMapping(value = "/api/stock-items/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "updateStockItem", summary = "Change a stock item or switch it off (DRUG_MANAGE); base unit and kind stay")
    StockItem update(@PathVariable UUID id, @Valid @RequestBody StockItemInput in) { CurrentUser u = user(); return items.update(u, here(u), id, in); }

    @PostMapping("/api/stock-items/from-medicines")
    @Idempotent
    @Operation(operationId = "addStockItemsFromMedicines", summary = "Make a stock item with the usual packs for every medicine that has none")
    FromMedicinesResult fromMedicines() { CurrentUser u = user(); return items.addFromMedicines(u, here(u)); }

    @PostMapping(value = "/api/stock-items/{id}/packs", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addStockPack", summary = "Add a pack size to an item (DRUG_MANAGE)")
    StockItem addPack(@PathVariable UUID id, @Valid @RequestBody PackInput in) { CurrentUser u = user(); return items.addPack(u, here(u), id, in); }

    @PutMapping(value = "/api/stock-packs/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "updateStockPack", summary = "Rename a pack, set its barcode, or switch it off (DRUG_MANAGE)")
    StockItem updatePack(@PathVariable UUID id, @Valid @RequestBody PackUpdate in) { CurrentUser u = user(); return items.updatePack(u, here(u), id, in); }

    @PostMapping(value = "/api/stock-items/{id}/batches", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addStockBatch", summary = "Record a batch: number, expiry month and the MRP printed on a pack (DRUG_MANAGE or STOCK_ADJUST)")
    StockItem addBatch(@PathVariable UUID id, @Valid @RequestBody BatchInput in) { CurrentUser u = user(); return items.addBatch(u, here(u), id, in); }

    @GetMapping("/api/stock-items/{id}/convert")
    @Operation(operationId = "convertStockQuantity", summary = "A quantity (of a pack, or base units) in base units, as packs and loose units, and priced with a batch")
    Conversion convert(@PathVariable UUID id, @RequestParam long qty, @RequestParam(required = false) UUID packId,
                       @RequestParam(required = false) UUID batchId) { CurrentUser u = user(); return items.convert(u, here(u), id, qty, packId, batchId); }

    @GetMapping("/api/stock-locations")
    @Operation(operationId = "listStockLocations", summary = "The working branch's stock locations")
    List<Location> locations(@RequestParam(defaultValue = "false") boolean includeInactive) { CurrentUser u = user(); return items.locations(u, here(u), includeInactive); }

    @PostMapping(value = "/api/stock-locations", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "addStockLocation", summary = "Add a stock location at the working branch (DRUG_MANAGE)")
    Location addLocation(@Valid @RequestBody LocationInput in) { CurrentUser u = user(); return items.addLocation(u, here(u), in); }

    @PutMapping(value = "/api/stock-locations/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "updateStockLocation", summary = "Rename a stock location or switch it off (DRUG_MANAGE)")
    Location updateLocation(@PathVariable UUID id, @Valid @RequestBody LocationInput in) { CurrentUser u = user(); return items.updateLocation(u, here(u), id, in); }
}
