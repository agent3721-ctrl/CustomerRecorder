package com.customerrecorder

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CustomerEditingTest {
    @Test fun editingCompanyUpdatesEveryVisibleFieldAndPrimaryContact() {
        val db = CustomerDatabase(ApplicationProvider.getApplicationContext<Context>())
        val id = db.addCustomer("张工", "原公司", "111", "旧备注")
        db.updateCompany(db.listCustomers().single().copy(name = "李工", company = "新公司",
            phone = "222", notes = "新备注", officeAddress = "公司地址", siteAddress = "现场地址",
            department = "技术部", title = "经理", email = "li@example.com", wechat = "li123"))
        val saved = db.listCustomers().single()
        assertEquals("新公司", saved.company)
        assertEquals("李工", saved.name)
        assertEquals("222", saved.phone)
        assertEquals("新备注", saved.notes)
        assertEquals("公司地址", saved.officeAddress)
        assertEquals("现场地址", saved.siteAddress)
        assertEquals("技术部", saved.department)
        assertEquals("经理", saved.title)
        assertEquals("li@example.com", saved.email)
        assertEquals("li123", saved.wechat)
        assertEquals("李工", db.listContacts(id).single().name)
        assertEquals("222", db.listContacts(id).single().phone)
    }
}
