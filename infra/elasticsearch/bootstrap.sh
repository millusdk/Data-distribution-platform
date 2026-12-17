#!/bin/sh
# Creates the indexes defined in indexes/ that don't exist yet: the local stand-in for the
# hosting provider's process, which creates and changes indexes in the real environments.
#
# Each file is the body of a create-index request (aliases, settings, mappings); its name,
# without .json, is the physical index name. Existing indexes are left as they are: a change to
# a mapping or settings goes through the hosting provider's process, locally by recreating the
# index (docker compose down -v).
set -eu

ES="${ELASTICSEARCH_URL:-http://elasticsearch:9200}"

for definition in /bootstrap/indexes/*.json; do
    index=$(basename "$definition" .json)
    status=$(curl -s -o /dev/null -w '%{http_code}' -I "$ES/$index")
    case "$status" in
        200)
            echo "Index $index exists"
            ;;
        404)
            curl -sS --fail-with-body -X PUT "$ES/$index" -H 'Content-Type: application/json' \
                --data-binary "@$definition" -o /dev/null
            echo "Created index $index"
            ;;
        *)
            echo "Could not check index $index: HTTP $status" >&2
            exit 1
            ;;
    esac
done
