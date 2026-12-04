package de.campusshop.dispatch.repository;

import de.campusshop.dispatch.config.DispatchProperties;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * DynamoDB implementation of {@link ShipmentRepository}. The table and both GSIs are pre-created by
 * the environment; never create them here. Use {@code GetItem} and {@code Query} only — no
 * {@code Scan}.
 *
 * <ul>
 *   <li>partition key {@code shipmentRef};</li>
 *   <li>{@code manifest-index}: partition key {@code manifestNo} (duplicate check);</li>
 *   <li>{@code carrier-dispatch-index}: partition key {@code carrierId}, sort key {@code dispatchDate}.</li>
 * </ul>
 *
 * <p>TODO (student): implement the five methods — see CW2 spec §4.2 and Appendix D.
 */
@Repository
@Profile("!inmemory")
public class DynamoShipmentRepository implements ShipmentRepository {

    static final String MANIFEST_INDEX = "manifest-index";
    static final String CARRIER_DISPATCH_INDEX = "carrier-dispatch-index";

    private final DynamoDbClient dynamo;
    private final String table;

    public DynamoShipmentRepository(DynamoDbClient dynamo, DispatchProperties properties) {
        this.dynamo = dynamo;
        this.table = properties.shipments().table();
    }

    @Override
    public void put(ShipmentItem item) {
        // TODO: implement (PutItem; write totalCharge with toPlainString())
        // types as in spec 4.2: S for text, N for numbers
        Map<String, AttributeValue> attrs = new HashMap<>();
        attrs.put("shipmentRef", AttributeValue.fromS(item.shipmentRef()));
        attrs.put("manifestNo", AttributeValue.fromS(item.manifestNo()));
        attrs.put("carrierId", AttributeValue.fromS(item.carrierId()));
        // YYYY-MM-DD strings sort like dates, so the carrier index sorts oldest first
        attrs.put("dispatchDate", AttributeValue.fromS(item.dispatchDate().toString()));
        attrs.put("registeredAt", AttributeValue.fromS(item.registeredAt().toString()));
        attrs.put("state", AttributeValue.fromS(item.state().name()));
        attrs.put("parcelCount", AttributeValue.fromN(String.valueOf(item.parcelCount())));
        // toPlainString so it never goes out as "1E+2" (spec appendix D)
        attrs.put("totalCharge", AttributeValue.fromN(item.totalCharge().toPlainString()));
        attrs.put("manifestKey", AttributeValue.fromS(item.manifestKey()));

        // conditional write (week 8) - never overwrite an existing shipment
        // if it exists -> exception -> service cleans up s3 and returns 500
        dynamo.putItem(PutItemRequest.builder()
                .tableName(table)
                .item(attrs)
                .conditionExpression("attribute_not_exists(shipmentRef)")
                .build());
    }

    @Override
    public Optional<ShipmentItem> get(String shipmentRef) {
        // TODO: implement (GetItem)
        GetItemResponse response = dynamo.getItem(GetItemRequest.builder()
                .tableName(table)
                .key(Map.of("shipmentRef", AttributeValue.fromS(shipmentRef)))
                .consistentRead(true) // so a GET right after the POST finds it
                .build());

        // not found -> empty map, never null -> 404 later
        if (!response.hasItem() || response.item().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(toShipment(response.item()));
    }

    @Override
    public boolean manifestExists(String manifestNo) {
        // TODO: implement (Query on manifest-index)
        // Query the GSI, never Scan (that reads the whole table). limit 1, just need to know if one exists
        // note: GSIs are eventually consistent, so two identical POSTs at once could both pass
        var response = dynamo.query(QueryRequest.builder()
                .tableName(table)
                .indexName(MANIFEST_INDEX)
                .keyConditionExpression("manifestNo = :m")
                .expressionAttributeValues(Map.of(":m", AttributeValue.fromS(manifestNo)))
                .limit(1)
                .build());
        return response.count() > 0;
    }

    @Override
    public List<ShipmentItem> listByCarrier(String carrierId) {
        // TODO: implement (Query on carrier-dispatch-index, oldest dispatchDate first)
        // query carrier index, ascending -> walk every page -> map back
        QueryRequest request = QueryRequest.builder()
                .tableName(table)
                .indexName(CARRIER_DISPATCH_INDEX)
                .keyConditionExpression("carrierId = :c")
                .expressionAttributeValues(Map.of(":c", AttributeValue.fromS(carrierId)))
                .scanIndexForward(true) // oldest dispatchDate first
                .build();

        // one query = one page (max 1MB). paginator fetches the rest so we get everything
        return dynamo.queryPaginator(request).items().stream()
                .map(this::toShipment)
                .toList();
    }

    @Override
    public void remove(String shipmentRef) {
        // TODO: implement (DeleteItem)
        dynamo.deleteItem(DeleteItemRequest.builder()
                .tableName(table)
                .key(Map.of("shipmentRef", AttributeValue.fromS(shipmentRef)))
                .build());
    }

    // opposite of put()
    private ShipmentItem toShipment(Map<String, AttributeValue> item) {
        return new ShipmentItem(
                item.get("shipmentRef").s(),
                item.get("manifestNo").s(),
                item.get("carrierId").s(),
                LocalDate.parse(item.get("dispatchDate").s()),
                Instant.parse(item.get("registeredAt").s()),
                ShipmentState.valueOf(item.get("state").s()),
                Integer.parseInt(item.get("parcelCount").n()),
                // never via double. dynamo returns 100.00 as "100", so put the 2dp back
                new BigDecimal(item.get("totalCharge").n()).setScale(2, RoundingMode.HALF_UP),
                item.get("manifestKey").s());
    }
}
