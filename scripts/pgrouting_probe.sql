-- Synthetic directed graph: no claim about real street geometry or speed.
CREATE EXTENSION postgis;
CREATE EXTENSION pgrouting;
SELECT version(), pgr_version();
CREATE TEMP TABLE edges (
    id bigint PRIMARY KEY, source bigint, target bigint,
    cost double precision, reverse_cost double precision DEFAULT -1
);
INSERT INTO edges VALUES (1,1,2,10,-1),(2,2,4,10,-1),(3,1,3,15,-1),(4,3,4,15,-1);
CREATE FUNCTION pg_temp.path_cost(a bigint, b bigint) RETURNS double precision
LANGUAGE sql AS $$
    SELECT max(agg_cost) FROM pgr_dijkstra(
        'SELECT id,source,target,cost,reverse_cost FROM edges', a,b,true
    );
$$;
DO $$
BEGIN
    IF pg_temp.path_cost(1,4) IS DISTINCT FROM 20::float8 THEN
        RAISE EXCEPTION 'baseline route mismatch';
    END IF;
    IF pg_temp.path_cost(4,1) IS NOT NULL THEN
        RAISE EXCEPTION 'illegal reverse route';
    END IF;
    UPDATE edges SET cost=50 WHERE id=2;
    IF pg_temp.path_cost(1,4) IS DISTINCT FROM 30::float8 THEN
        RAISE EXCEPTION 'cost update did not change route';
    END IF;
    UPDATE edges SET cost=-1 WHERE id IN (2,4);
    IF pg_temp.path_cost(1,4) IS NOT NULL THEN
        RAISE EXCEPTION 'closed road was traversed';
    END IF;
END $$;
-- Edge-state graph: omit the forbidden transition from incoming road 1 to road 2.
TRUNCATE edges;
INSERT INTO edges VALUES (1,100,1,10,-1),(2,100,3,15,-1),
    (3,3,4,15,-1),(4,2,200,0.01,-1),(5,4,200,0.01,-1);
DO $$
BEGIN
    IF abs(coalesce(pg_temp.path_cost(100,200),-1)-30.01)>0.000001 THEN
        RAISE EXCEPTION 'forbidden transition was not avoided';
    END IF;
END $$;
SELECT 'five synthetic assertions passed' AS result;
