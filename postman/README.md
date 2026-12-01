La simulación local de Inventario ofrece `GET /items` con `q`, `page` y `limit`. La respuesta tiene `{items, total, page, limit, totalPages}`. `GET /items/{id}` devuelve el artículo con `_id` o el `404` de NestJS cuando falta. La simulación usa ObjectId y funciona sin credenciales.

En una terminal:

```powershell
postman simulation run postman/simulations/inventory.sim.yaml --port 4900 --output ndjson --no-history
```

En otra terminal:

```powershell
$env:MENU_INVENTORY_SIMULATION_URL = 'http://localhost:4900/inventory/api/v1'
.\gradlew.bat test --tests '*InventoryClientTest' --rerun-tasks
Remove-Item Env:MENU_INVENTORY_SIMULATION_URL
```

La prueba ejecuta el cliente HTTP de Menú y comprueba `_id`, los ObjectId en mayúsculas y el `404` de un artículo inválido. Sin la variable usa el servidor HTTP local de las pruebas. Los eventos `request` de la simulación muestran las llamadas que hizo el cliente.
