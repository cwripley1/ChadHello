-- Finance is no longer part of ChadHello. Nothing in the server has used these since /plaid/ was removed.
-- This only deletes the saved copies. It tells Plaid nothing, so a bank linked back then keeps working elsewhere.
DROP TABLE banks;
DROP TABLE plaid_keys;
DROP TABLE real_links;
