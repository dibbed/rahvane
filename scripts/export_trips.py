import argparse
import json
from datetime import UTC, datetime
from pathlib import Path

from rahvane.trips import TripStore


def main():
    parser = argparse.ArgumentParser(description="Export retained local timing observations")
    parser.add_argument("--db", type=Path, required=True)
    parser.add_argument("--purge-only", action="store_true")
    args = parser.parse_args()
    if not args.db.is_file():
        parser.error("Trip database does not exist")
    store = TripStore(args.db)
    if args.purge_only:
        store.purge(datetime.now(UTC))
        return
    print(json.dumps([row.model_dump(mode="json") for row in store.observations(datetime.now(UTC))]))


if __name__ == "__main__":
    main()
