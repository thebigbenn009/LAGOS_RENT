#!/usr/bin/env zsh
# ==============================================================================
# LAGOS RENT — INTERACTIVE COPY-PASTE E2E VERIFICATION STEPS (ZSH-SAFE)
# ==============================================================================
# Safe to copy and paste block-by-block directly into an interactive Zsh/Bash
# terminal. Never aborts on error or closes your terminal session.
# Note: Start with Step 0 so CORRELATION_ID is set, then paste each step in order.

# ------------------------------------------------------------------------------
# Step 0: Initialize Trace Correlation ID
# ------------------------------------------------------------------------------
CORRELATION_ID="e2e-trace-$(uuidgen | tr '[:upper:]' '[:lower:]')"
echo "Trace Correlation ID: $CORRELATION_ID"

# ------------------------------------------------------------------------------
# Step 1: Landlord Authentication via Keycloak
# ------------------------------------------------------------------------------
LANDLORD_HTTP=$(curl -s -w '\nHTTP_STATUS:%{http_code}' \
  -X POST 'http://localhost:8180/realms/lagos-rent/protocol/openid-connect/token' \
  -d 'client_id=web-application' \
  -d 'grant_type=password' \
  -d 'username=landlord_test' \
  -d 'password=Password123!')
echo "$LANDLORD_HTTP" | grep '^HTTP_STATUS:'
LANDLORD_BODY=$(echo "$LANDLORD_HTTP" | grep -v '^HTTP_STATUS:')
echo "$LANDLORD_BODY" | jq . 2>/dev/null || echo "$LANDLORD_BODY"
LANDLORD_TOKEN=$(echo "$LANDLORD_BODY" | jq -r '.access_token // empty')
echo "Landlord Token Length: ${#LANDLORD_TOKEN} (prefix: ${LANDLORD_TOKEN:0:20}...)"

# ------------------------------------------------------------------------------
# Step 2: Account Service Profile Verification
# ------------------------------------------------------------------------------
ACCOUNT_HTTP=$(curl -s -w '\nHTTP_STATUS:%{http_code}' \
  -X GET 'http://localhost:8080/api/v1/accounts/me' \
  -H "Authorization: Bearer $LANDLORD_TOKEN" \
  -H "X-Correlation-ID: $CORRELATION_ID")
echo "$ACCOUNT_HTTP" | grep '^HTTP_STATUS:'
ACCOUNT_BODY=$(echo "$ACCOUNT_HTTP" | grep -v '^HTTP_STATUS:')
echo "$ACCOUNT_BODY" | jq . 2>/dev/null || echo "$ACCOUNT_BODY"
LANDLORD_ACCOUNT_ID=$(echo "$ACCOUNT_BODY" | jq -r '.id // empty')
echo "Verified Account ID: $LANDLORD_ACCOUNT_ID"

# ------------------------------------------------------------------------------
# Step 3: Listing Service — Create Property in Lekki Phase 1
# ------------------------------------------------------------------------------
PROP_HTTP=$(curl -s -w '\nHTTP_STATUS:%{http_code}' \
  -X POST 'http://localhost:8080/api/v1/properties' \
  -H "Authorization: Bearer $LANDLORD_TOKEN" \
  -H "X-Correlation-ID: $CORRELATION_ID" \
  -H 'Content-Type: application/json' \
  -d '{
    "title": "Admiralty Luxury Heights",
    "lga": "Eti-Osa",
    "area": "Lekki Phase 1",
    "addressLine1": "28 Admiralty Way",
    "landmark": "Beside Sailors Lounge",
    "latitude": 6.4475,
    "longitude": 3.4730
  }')
echo "$PROP_HTTP" | grep '^HTTP_STATUS:'
PROP_BODY=$(echo "$PROP_HTTP" | grep -v '^HTTP_STATUS:')
echo "$PROP_BODY" | jq . 2>/dev/null || echo "$PROP_BODY"
PROP_ID=$(echo "$PROP_BODY" | jq -r '.id // empty')
echo "Created Property ID: $PROP_ID"

# ------------------------------------------------------------------------------
# Step 4: Listing Service — Add Rental Unit (Penthouse 4A)
# ------------------------------------------------------------------------------
UNIT_HTTP=$(curl -s -w '\nHTTP_STATUS:%{http_code}' \
  -X POST "http://localhost:8080/api/v1/properties/$PROP_ID/units" \
  -H "Authorization: Bearer $LANDLORD_TOKEN" \
  -H "X-Correlation-ID: $CORRELATION_ID" \
  -H 'Content-Type: application/json' \
  -d '{
    "unitNumber": "Penthouse 4A",
    "unitType": "APARTMENT",
    "bedrooms": 4,
    "bathrooms": 4,
    "toilets": 5,
    "sizeSqMeters": 220.0,
    "floorNumber": 4
  }')
echo "$UNIT_HTTP" | grep '^HTTP_STATUS:'
UNIT_BODY=$(echo "$UNIT_HTTP" | grep -v '^HTTP_STATUS:')
echo "$UNIT_BODY" | jq . 2>/dev/null || echo "$UNIT_BODY"
UNIT_ID=$(echo "$UNIT_BODY" | jq -r '.id // empty')
echo "Created Unit ID: $UNIT_ID"

# ------------------------------------------------------------------------------
# Step 5: Listing Service — Create Listing with Itemized Fees
# ------------------------------------------------------------------------------
LISTING_HTTP=$(curl -s -w '\nHTTP_STATUS:%{http_code}' \
  -X POST "http://localhost:8080/api/v1/units/$UNIT_ID/listings" \
  -H "Authorization: Bearer $LANDLORD_TOKEN" \
  -H "X-Correlation-ID: $CORRELATION_ID" \
  -H 'Content-Type: application/json' \
  -d '{
    "title": "Waterfront 4 Bedroom Penthouse in Lekki Phase 1",
    "description": "Stunning water view with private elevator, gym, and 24/7 power.",
    "rentAmount": 8000000.00,
    "rentPeriod": "ANNUALLY",
    "availableFrom": "2026-11-01",
    "fees": [
      {
        "feeType": "CAUTION_DEPOSIT",
        "amount": 800000.00,
        "recipient": "LANDLORD",
        "frequency": "ONE_OFF",
        "isRefundable": true,
        "explanation": "Refundable security deposit against damages."
      },
      {
        "feeType": "SERVICE_CHARGE",
        "amount": 1200000.00,
        "recipient": "PROPERTY_MANAGER",
        "frequency": "ANNUALLY",
        "isRefundable": false,
        "explanation": "Diesel generation, private security, facility management."
      },
      {
        "feeType": "LEGAL_AND_COUNSEL",
        "amount": 400000.00,
        "recipient": "AGENT",
        "frequency": "ONE_OFF",
        "isRefundable": false,
        "explanation": "Legal drafting and documentation fee."
      }
    ]
  }')
echo "$LISTING_HTTP" | grep '^HTTP_STATUS:'
LISTING_BODY=$(echo "$LISTING_HTTP" | grep -v '^HTTP_STATUS:')
echo "$LISTING_BODY" | jq . 2>/dev/null || echo "$LISTING_BODY"
LISTING_ID=$(echo "$LISTING_BODY" | jq -r '.id // empty')
MOVE_IN_TOTAL=$(echo "$LISTING_BODY" | jq -r '.moveInTotal // empty')
echo "Created Listing ID: $LISTING_ID (Move-in Total: $MOVE_IN_TOTAL)"

# ------------------------------------------------------------------------------
# Step 6: Submit Listing for Admin Review
# ------------------------------------------------------------------------------
SUBMIT_HTTP=$(curl -s -w '\nHTTP_STATUS:%{http_code}' \
  -X POST "http://localhost:8080/api/v1/listings/$LISTING_ID/submit" \
  -H "Authorization: Bearer $LANDLORD_TOKEN" \
  -H "X-Correlation-ID: $CORRELATION_ID")
echo "$SUBMIT_HTTP" | grep '^HTTP_STATUS:'
SUBMIT_BODY=$(echo "$SUBMIT_HTTP" | grep -v '^HTTP_STATUS:')
echo "$SUBMIT_BODY" | jq . 2>/dev/null || echo "$SUBMIT_BODY"

# ------------------------------------------------------------------------------
# Step 7a: Admin Review & Approval — Admin Auth
# ------------------------------------------------------------------------------
ADMIN_HTTP=$(curl -s -w '\nHTTP_STATUS:%{http_code}' \
  -X POST 'http://localhost:8180/realms/lagos-rent/protocol/openid-connect/token' \
  -d 'client_id=web-application' \
  -d 'grant_type=password' \
  -d 'username=admin_test' \
  -d 'password=Password123!')
echo "$ADMIN_HTTP" | grep '^HTTP_STATUS:'
ADMIN_BODY=$(echo "$ADMIN_HTTP" | grep -v '^HTTP_STATUS:')
echo "$ADMIN_BODY" | jq . 2>/dev/null || echo "$ADMIN_BODY"
ADMIN_TOKEN=$(echo "$ADMIN_BODY" | jq -r '.access_token // empty')
echo "Admin Token Length: ${#ADMIN_TOKEN} (prefix: ${ADMIN_TOKEN:0:20}...)"

# ------------------------------------------------------------------------------
# Step 7b: Admin Review & Approval — Fetch Latest Version
# ------------------------------------------------------------------------------
LATEST_HTTP=$(curl -s -w '\nHTTP_STATUS:%{http_code}' \
  -X GET "http://localhost:8080/api/v1/listings/$LISTING_ID" \
  -H "Authorization: Bearer $LANDLORD_TOKEN" \
  -H "X-Correlation-ID: $CORRELATION_ID")
echo "$LATEST_HTTP" | grep '^HTTP_STATUS:'
LATEST_BODY=$(echo "$LATEST_HTTP" | grep -v '^HTTP_STATUS:')
echo "$LATEST_BODY" | jq . 2>/dev/null || echo "$LATEST_BODY"
CURRENT_VERSION=$(echo "$LATEST_BODY" | jq -r '.version // empty')
echo "Current Version: $CURRENT_VERSION"

# ------------------------------------------------------------------------------
# Step 7c: Admin Review & Approval — Approve Listing
# ------------------------------------------------------------------------------
APPROVE_HTTP=$(curl -s -w '\nHTTP_STATUS:%{http_code}' \
  -X POST "http://localhost:8080/api/v1/admin/listings/$LISTING_ID/approve" \
  -H "Authorization: Bearer $ADMIN_TOKEN" \
  -H "X-Correlation-ID: $CORRELATION_ID" \
  -H 'Content-Type: application/json' \
  -d '{
    "reason": "Listing details and transparent fees verified.",
    "expectedVersion": '"$CURRENT_VERSION"'
  }')
echo "$APPROVE_HTTP" | grep '^HTTP_STATUS:'
APPROVE_BODY=$(echo "$APPROVE_HTTP" | grep -v '^HTTP_STATUS:')
echo "$APPROVE_BODY" | jq . 2>/dev/null || echo "$APPROVE_BODY"

# ------------------------------------------------------------------------------
# Step 8: Landlord Publishes Listing (Triggers Outbox Event)
# ------------------------------------------------------------------------------
PUBLISH_HTTP=$(curl -s -w '\nHTTP_STATUS:%{http_code}' \
  -X POST "http://localhost:8080/api/v1/listings/$LISTING_ID/publish" \
  -H "Authorization: Bearer $LANDLORD_TOKEN" \
  -H "X-Correlation-ID: $CORRELATION_ID")
echo "$PUBLISH_HTTP" | grep '^HTTP_STATUS:'
PUBLISH_BODY=$(echo "$PUBLISH_HTTP" | grep -v '^HTTP_STATUS:')
echo "$PUBLISH_BODY" | jq . 2>/dev/null || echo "$PUBLISH_BODY"

# ------------------------------------------------------------------------------
# Step 9: Wait 2 seconds for Outbox Publisher & RabbitMQ consumer
# ------------------------------------------------------------------------------
sleep 2

# ------------------------------------------------------------------------------
# Step 10: Public Tenant Queries Search API (Unauthenticated)
# ------------------------------------------------------------------------------
SEARCH_HTTP=$(curl -s -w '\nHTTP_STATUS:%{http_code}' \
  -X GET 'http://localhost:8080/api/v1/search/listings?area=Lekki%20Phase%201&bedrooms=4' \
  -H "X-Correlation-ID: $CORRELATION_ID")
echo "$SEARCH_HTTP" | grep '^HTTP_STATUS:'
SEARCH_BODY=$(echo "$SEARCH_HTTP" | grep -v '^HTTP_STATUS:')
echo "$SEARCH_BODY" | jq . 2>/dev/null || echo "$SEARCH_BODY"
MATCH_COUNT=$(echo "$SEARCH_BODY" | jq --arg id "$LISTING_ID" '[.content[]? | select(.listingId == $id) | .listingId] | length' 2>/dev/null || echo 0)
echo "Matched Listing Count for $LISTING_ID: $MATCH_COUNT"
