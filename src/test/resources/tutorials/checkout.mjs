import { subtotal } from './pricing.mjs';

const total = subtotal(order.unitPrice, order.cups);
globalThis.receipt = order.drink + ': ' + total + ' cents';
