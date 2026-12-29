package com.warehouse.mapper;

import com.warehouse.dto.StockTransferDto;
import com.warehouse.entity.StockTransfer;
import com.warehouse.entity.StockTransferItem;
import com.warehouse.entity.Customer;
import com.warehouse.repository.CustomerRepository;
import com.warehouse.service.StockService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class StockTransferMapper {

    private final StockService stockService;
    private final CustomerRepository customerRepository;

    public StockTransferDto toDto(StockTransfer entity) {
        StockTransferDto dto = mapBase(entity);
        if (dto != null && dto.getCustomerId() != null) {
            customerRepository.findById(dto.getCustomerId())
                    .ifPresent(customer -> dto.setLinkedCustomer(toLinkedCustomer(customer)));
        }
        return dto;
    }

    /** Everything except the linked customer, which listings resolve in one batched query. */
    private StockTransferDto mapBase(StockTransfer entity) {
        if (entity == null) {
            return null;
        }

        StockTransferDto dto = new StockTransferDto();
        dto.setId(entity.getId());
        dto.setQuantity(entity.getQuantity());
        dto.setDriverName(entity.getDriverName());
        dto.setDriverTcId(entity.getDriverTcId());
        dto.setDriverPhone(entity.getDriverPhone());
        dto.setVehiclePlate(entity.getVehiclePlate());
        dto.setCarrierPending(entity.isCarrierPending());
        dto.setReturnedQuantity(entity.getReturnedQuantity());
        dto.setHandoverToName(entity.getHandoverToName());
        dto.setHandoverToPhone(entity.getHandoverToPhone());
        dto.setHandedOverBy(entity.getHandedOverBy());
        dto.setStatus(entity.getStatus());
        dto.setTransferType(entity.getTransferType());
        dto.setTransferDate(entity.getTransferDate());
        dto.setScheduledDeliveryAt(entity.getScheduledDeliveryAt());
        dto.setCompletedDate(entity.getCompletedDate());
        dto.setCancelledDate(entity.getCancelledDate());
        dto.setNotes(entity.getNotes());
        dto.setCancellationReason(entity.getCancellationReason());
        dto.setCustomerFullName(entity.getCustomerFullName());
        dto.setCustomerPhone(entity.getCustomerPhone());
        dto.setCustomerAddress(entity.getCustomerAddress());
        dto.setOrderId(entity.getOrderId());
        dto.setOrderNumber(entity.getOrderNumber());
        dto.setPaperSlipNo(entity.getPaperSlipNo());
        dto.setCustomerId(entity.getCustomerId());
        dto.setCompletionNote(entity.getCompletionNote());
        dto.setCreatedBy(entity.getCreatedBy());
        dto.setCreatedAt(entity.getCreatedAt());
        dto.setUpdatedAt(entity.getUpdatedAt());
        dto.setApprovalStatus(entity.getApprovalStatus());
        dto.setApprovalRequestedBy(entity.getApprovalRequestedBy());
        dto.setApprovalRequestedAt(entity.getApprovalRequestedAt());
        dto.setApprovalDecisionBy(entity.getApprovalDecisionBy());
        dto.setApprovalDecisionAt(entity.getApprovalDecisionAt());
        dto.setApprovalNote(entity.getApprovalNote());
        dto.setDeleteRequest(entity.isDeleteRequest());

        if (entity.getSourceWarehouse() != null) {
            StockTransferDto.SimpleWarehouseDto sourceDto = new StockTransferDto.SimpleWarehouseDto();
            sourceDto.setId(entity.getSourceWarehouse().getId());
            sourceDto.setName(entity.getSourceWarehouse().getName());
            sourceDto.setLocation(entity.getSourceWarehouse().getLocation());
            sourceDto.setWarehouseType(
                    entity.getSourceWarehouse().getWarehouseType() != null
                            ? entity.getSourceWarehouse().getWarehouseType().name()
                            : null
            );
            dto.setSourceWarehouse(sourceDto);
        }

        if (entity.getDestinationWarehouse() != null) {
            StockTransferDto.SimpleWarehouseDto destDto = new StockTransferDto.SimpleWarehouseDto();
            destDto.setId(entity.getDestinationWarehouse().getId());
            destDto.setName(entity.getDestinationWarehouse().getName());
            destDto.setLocation(entity.getDestinationWarehouse().getLocation());
            destDto.setWarehouseType(
                    entity.getDestinationWarehouse().getWarehouseType() != null
                            ? entity.getDestinationWarehouse().getWarehouseType().name()
                            : null
            );
            dto.setDestinationWarehouse(destDto);
        }

        if (entity.getProduct() != null) {
            dto.setProduct(mapProduct(entity.getProduct().getId(), entity.getProduct().getName(), entity.getProduct().getSku()));
        }

        mapItems(entity, dto);

        return dto;
    }

    public List<StockTransferDto> toDtoList(List<StockTransfer> entities) {
        if (entities == null) {
            return null;
        }
        List<StockTransferDto> dtos = entities.stream()
                .map(this::mapBase)
                .collect(Collectors.toList());
        attachLinkedCustomers(dtos);
        return dtos;
    }

    /** One query for the whole page instead of one per matched delivery. */
    private void attachLinkedCustomers(List<StockTransferDto> dtos) {
        List<Long> ids = dtos.stream()
                .filter(Objects::nonNull)
                .map(StockTransferDto::getCustomerId)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        if (ids.isEmpty()) return;
        Map<Long, Customer> byId = customerRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(Customer::getId, Function.identity()));
        for (StockTransferDto dto : dtos) {
            if (dto == null || dto.getCustomerId() == null) continue;
            Customer customer = byId.get(dto.getCustomerId());
            if (customer != null) dto.setLinkedCustomer(toLinkedCustomer(customer));
        }
    }

    private StockTransferDto.LinkedCustomerDto toLinkedCustomer(Customer customer) {
        return new StockTransferDto.LinkedCustomerDto(
                customer.getId(), customer.getFirstName(), customer.getLastName(),
                customer.getEmail(), customer.getPhone());
    }

    private void mapItems(StockTransfer entity, StockTransferDto dto) {
        List<StockTransferItem> itemEntities = entity.getItems();
        if (itemEntities != null && !itemEntities.isEmpty()) {
            List<StockTransferDto.TransferItemDto> itemDtos = itemEntities.stream()
                    .map(item -> {
                        StockTransferDto.TransferItemDto dtoItem = new StockTransferDto.TransferItemDto();
                        dtoItem.setId(item.getId());
                        dtoItem.setStockId(item.getStockId());
                        dtoItem.setQuantity(item.getQuantity());
                        dtoItem.setReturnedQuantity(item.getReturnedQuantity());
                        dtoItem.setOrderQuantity(item.getOrderQuantity());
                        dtoItem.setDeductedByOrder(item.getDeductedByOrder());
                        dtoItem.setUntouchedQuantity(item.getUntouchedQuantity());
                    if (item.getStockId() != null) {
                        stockService.getStockById(item.getStockId()).ifPresent(stock -> {
                            dtoItem.setCustomerName(stock.getCustomerName());
                            dtoItem.setCustomerPhone(stock.getCustomerPhone());
                        });
                    }
                        if (item.getProduct() != null) {
                            dtoItem.setProduct(mapProduct(item.getProduct().getId(), item.getProduct().getName(), item.getProduct().getSku()));
                        }
                        return dtoItem;
                    })
                    .collect(Collectors.toList());

            dto.setItems(itemDtos);

            int totalQuantity = itemEntities.stream()
                    .map(StockTransferItem::getQuantity)
                    .filter(Objects::nonNull)
                    .mapToInt(Integer::intValue)
                    .sum();

            dto.setTotalQuantity(totalQuantity > 0 ? totalQuantity : dto.getQuantity());
            dto.setQuantity(dto.getTotalQuantity());

            long productCount = itemEntities.stream()
                    .map(item -> item.getProduct() != null ? item.getProduct().getId() : null)
                    .filter(Objects::nonNull)
                    .distinct()
                    .count();
            dto.setUniqueProductCount((int) productCount);

            if (dto.getProduct() == null && !itemEntities.isEmpty()) {
                StockTransferItem firstItem = itemEntities.get(0);
                if (firstItem.getProduct() != null) {
                    dto.setProduct(mapProduct(firstItem.getProduct().getId(), firstItem.getProduct().getName(), firstItem.getProduct().getSku()));
                }
            }
        } else {
            dto.setTotalQuantity(dto.getQuantity());
            dto.setUniqueProductCount(dto.getProduct() != null ? 1 : 0);
        }
    }

    private StockTransferDto.SimpleProductDto mapProduct(Long id, String name, String sku) {
        StockTransferDto.SimpleProductDto productDto = new StockTransferDto.SimpleProductDto();
        productDto.setId(id);
        productDto.setName(name);
        productDto.setSku(sku);
        return productDto;
    }
}

