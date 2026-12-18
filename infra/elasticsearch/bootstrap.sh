#!/bin/sh
# Sets up Elasticsearch as the hosting provider's process does in the real environments: the
# local stand-in for it.
#
# 1. Lifecycle policies (lifecycle-policies/) and index templates (index-templates/): each file
#    is the body of a put request, named after the policy or template. They are applied on
#    every run, so a change takes effect on the next start; a template only affects indexes
#    and data stream backing indexes created after it.
# 2. Indexes (indexes/) that don't exist yet. Each file is the body of a create-index request
#    (aliases, settings, mappings); its name, without .json, is the physical index name.
#    Existing indexes are left as they are: a change to a mapping or settings goes through the
#    hosting provider's process, locally by recreating the index (docker compose down -v).
set -eu

ES="${ELASTICSEARCH_URL:-http://elasticsearch:9200}"

put() {
    curl -sS --fail-with-body -X PUT "$ES/$1" -H 'Content-Type: application/json' \
        --data-binary "@$2" -o /dev/null
}

for definition in /bootstrap/lifecycle-policies/*.json; do
    policy=$(basename "$definition" .json)
    put "_ilm/policy/$policy" "$definition"
    echo "Applied lifecycle policy $policy"
done

for definition in /bootstrap/index-templates/*.json; do
    template=$(basename "$definition" .json)
    put "_index_template/$template" "$definition"
    echo "Applied index template $template"
done

for definition in /bootstrap/indexes/*.json; do
    index=$(basename "$definition" .json)
    status=$(curl -s -o /dev/null -w '%{http_code}' -I "$ES/$index")
    case "$status" in
        200)
            echo "Index $index exists"
            ;;
        404)
            put "$index" "$definition"
            echo "Created index $index"
            ;;
        *)
            echo "Could not check index $index: HTTP $status" >&2
            exit 1
            ;;
    esac
done
