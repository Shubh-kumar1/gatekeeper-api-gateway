CREATE TABLE IF NOT EXISTS route_release (
    revision BIGINT PRIMARY KEY,
    destination VARCHAR(32) NOT NULL,
    action VARCHAR(24) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);
INSERT INTO route_release (revision, destination, action)
SELECT 1, 'orders-v1', 'Initial release'
WHERE NOT EXISTS (SELECT 1 FROM route_release);
