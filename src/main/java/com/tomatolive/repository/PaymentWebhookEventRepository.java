
package com.tomatolive.repository;

import com.tomatolive.entity.PaymentWebhookEvent;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentWebhookEventRepository
        extends JpaRepository<PaymentWebhookEvent, String> {
}
